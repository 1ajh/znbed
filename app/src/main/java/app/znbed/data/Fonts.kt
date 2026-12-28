package app.znbed.data

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.io.InputStream

/** [variable] fonts carry their own bold; the rest are thickened by Android. */
data class FontChoice(val id: String, val label: String, val variable: Boolean = false)

/** Built-in fonts live in assets/fonts next to their licences; imported ones in files/fonts. */
object Fonts {
    const val SYSTEM = "system"
    private const val IMPORTED = "file:"
    private const val MAX_IMPORT_BYTES = 20 * 1024 * 1024

    val groups: List<Pair<String, List<FontChoice>>> = listOf(
        "Clean" to listOf(
            FontChoice(SYSTEM, "System"), FontChoice("figtree", "Figtree", true), FontChoice("outfit", "Outfit", true),
            FontChoice("lexend", "Lexend", true), FontChoice("spacegrotesk", "Space Grotesk", true),
            FontChoice("atkinsonhyperlegible", "Hyperlegible"),
        ),
        "Rounded" to listOf(
            FontChoice("quicksand", "Quicksand", true), FontChoice("nunito", "Nunito", true), FontChoice("comfortaa", "Comfortaa", true),
        ),
        "Handwritten" to listOf(
            FontChoice("itim", "Itim"), FontChoice("patrickhand", "Patrick Hand"), FontChoice("caveat", "Caveat", true),
        ),
        "Serif" to listOf(FontChoice("lora", "Lora", true), FontChoice("dmserifdisplay", "DM Serif Display")),
        "Mono" to listOf(FontChoice("jetbrainsmono", "JetBrains Mono", true), FontChoice("spacemono", "Space Mono")),
        "Display" to listOf(
            FontChoice("bebasneue", "Bebas Neue"), FontChoice("vt323", "VT323"), FontChoice("pixelifysans", "Pixelify Sans", true),
        ),
    )

    private val loaded = HashMap<String, Typeface>()

    /** Falls back to the system font if [id] is unknown or its file is gone or damaged. */
    fun typeface(context: Context, id: String, bold: Boolean = false): Typeface = loaded.getOrPut("$id|$bold") {
        // Some phones have their own font for apps and keep Android's as the default. A plain text view knows which.
        val own = TextView(context).typeface ?: Typeface.DEFAULT
        val system = if (bold) Typeface.create(own, Typeface.BOLD) else own
        val choice = groups.firstNotNullOfOrNull { g -> g.second.find { it.id == id && id != SYSTEM } }
        val builder = when {
            id.startsWith(IMPORTED) -> Typeface.Builder(File(dir(context), File(id.removePrefix(IMPORTED)).name))
            choice != null ->
                // Several of these files default to a thin weight, so always ask for one.
                Typeface.Builder(context.assets, "fonts/$id.ttf").setFontVariationSettings("'wght' ${if (bold) 700 else 400}")
            else -> return system
        }
        val face = load(builder) ?: return system
        if (bold && choice?.variable != true) Typeface.create(face, Typeface.BOLD) else face
    }

    fun imported(context: Context): List<FontChoice> = dir(context).listFiles().orEmpty()
        .filter { it.extension.lowercase() in setOf("ttf", "otf") }.sortedBy { it.name.lowercase() }
        .map { FontChoice(IMPORTED + it.name, it.nameWithoutExtension) }

    /**
     * Copies a font in and returns it, or null if the file isn't a usable font. Call off the main
     * thread. Always writes a new file: Android maps fonts into memory, so replacing one in use
     * could crash the app.
     */
    fun import(context: Context, uri: Uri): FontChoice? {
        var target: File? = null
        var done = false
        try {
            val shown = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Imported.ttf"
            val base = shown.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(40).ifEmpty { "Imported" }
            val ext = if (shown.endsWith(".otf", true)) "otf" else "ttf"
            val file = generateSequence(1) { it + 1 }
                .map { File(dir(context), if (it == 1) "$base.$ext" else "$base $it.$ext") }.first { !it.exists() }
            target = file
            val input = context.contentResolver.openInputStream(uri) ?: return null
            done = input.use { copyUpTo(MAX_IMPORT_BYTES, it, file) } && looksLikeFont(file) && load(Typeface.Builder(file)) != null
            return if (done) FontChoice(IMPORTED + file.name, file.nameWithoutExtension) else null
        } catch (e: IOException) {
            Log.w("znbed", "Font import failed", e)
        } catch (e: RuntimeException) { // whatever the other app's file provider throws
            Log.w("znbed", "Font import failed", e)
        } finally {
            if (!done) target?.delete()
        }
        return null
    }

    /** TrueType and OpenType files start with one of these. */
    private fun looksLikeFont(file: File): Boolean {
        val head = ByteArray(4)
        if (file.inputStream().use { it.read(head) } < 4) return false
        return head.contentEquals(byteArrayOf(0, 1, 0, 0)) || String(head, Charsets.ISO_8859_1) in setOf("OTTO", "true", "ttcf")
    }

    /** False if [input] is longer than [limit], so a huge file picked by mistake can't fill the phone. */
    private fun copyUpTo(limit: Int, input: InputStream, to: File): Boolean {
        val buffer = ByteArray(64 * 1024)
        var total = 0
        to.outputStream().use { out ->
            while (total <= limit) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                out.write(buffer, 0, n)
            }
        }
        return total <= limit
    }

    fun licences(context: Context): String = groups.flatMap { it.second }.filter { it.id != SYSTEM }.joinToString("\n\n\n") {
        it.label + "\n\n" + context.assets.open("fonts/${it.id}.txt").bufferedReader().use { r -> r.readText().trim() }
    }

    private fun load(builder: Typeface.Builder): Typeface? = try {
        builder.build()
    } catch (e: RuntimeException) {
        Log.w("znbed", "Unusable font", e)
        null
    }

    private fun dir(context: Context) = File(context.filesDir, "fonts").apply { mkdirs() }
}
