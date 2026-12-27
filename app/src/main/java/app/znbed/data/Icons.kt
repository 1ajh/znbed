package app.znbed.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException

/** How icons are drawn. The setting is one of these, or [PACK] followed by a package name. */
object Icons {
    const val CALM = "calm"
    /** Drawn lines from [LineIcons]. */
    const val LINES = "lines"
    const val ORIGINAL = "original"
    const val NONE = "none"
    const val PACK = "pack:"

    /** The markers icon packs declare so launchers can find them. Also listed in the manifest. */
    private val packActions = listOf(
        "com.novalauncher.THEME", "org.adw.launcher.THEMES", "com.gau.go.launcherex.theme", "com.anddoes.launcher.THEME",
    )

    /** Installed icon packs: setting value to name. */
    fun packs(context: Context): List<Pair<String, String>> = packActions
        .flatMap { context.packageManager.queryIntentActivities(Intent(it), 0) }
        .distinctBy { it.activityInfo.packageName }
        .map { PACK + it.activityInfo.packageName to it.activityInfo.applicationInfo.loadLabel(context.packageManager).toString() }
        .sortedBy { it.second.lowercase() }

    fun original(icon: Drawable, size: Int): Bitmap = bitmap(size) { icon.drawIn(it, 0, size) }

    /**
     * Every app the same way: one white symbol, as large as the space allows.
     * Without a usable symbol, [drawn] if there is one, otherwise its first letter.
     */
    fun calm(icon: Drawable, size: Int, name: String, drawn: () -> Bitmap? = { null }): Bitmap {
        val symbol = Symbols.of(icon, size) ?: drawn()
        return bitmap(size) { canvas ->
            val smooth = Paint(Paint.ANTI_ALIAS_FLAG)
            if (symbol == null) {
                smooth.apply { color = Color.WHITE; textSize = size.toFloat(); typeface = Typeface.DEFAULT_BOLD }
                val letter = name.trim().take(1).uppercase()
                val b = Rect()
                smooth.getTextBounds(letter, 0, letter.length, b)
                if (b.isEmpty) return@bitmap
                // As tall as the symbols are, going by the letter itself and not its line.
                val scale = minOf(size * 0.68f / b.height(), size * 0.78f / b.width())
                canvas.translate(size / 2f, size / 2f)
                canvas.scale(scale, scale)
                canvas.drawText(letter, -b.exactCenterX(), -b.exactCenterY(), smooth)
                return@bitmap
            }
            canvas.drawBitmap(symbol, 0f, 0f, null)
        }
    }

    /** Raise this when the drawing changes, so phones don't keep showing icons cached by an older version. */
    const val DRAWING = 5

    fun Drawable.drawIn(canvas: Canvas, from: Int, to: Int) {
        setBounds(from, from, to, to)
        draw(canvas)
    }

    inline fun bitmap(size: Int, draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
}

/** What an icon pack's appfilter.xml says. */
class PackFilter(
    val icons: Map<ComponentName, String>,
    val backs: List<String>, val masks: List<String>, val overs: List<String>, val scale: Float,
) {
    companion object {
        /** Packs list tens of thousands of apps, so only the ones [keep] accepts are held. */
        fun parse(xml: XmlPullParser, keep: (packageName: String) -> Boolean): PackFilter {
            val icons = HashMap<ComponentName, String>()
            val backs = ArrayList<String>(); val masks = ArrayList<String>(); val overs = ArrayList<String>()
            var scale = 1f
            fun images(into: MutableList<String>) {
                for (i in 0 until xml.attributeCount) if (xml.getAttributeName(i).startsWith("img")) into += xml.getAttributeValue(i)
            }
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "item" -> {
                        val component = xml.getAttributeValue(null, "component") ?: continue
                        val drawable = xml.getAttributeValue(null, "drawable") ?: continue
                        val flat = component.substringAfter('{', "").substringBefore('}')
                        if (!keep(flat.substringBefore('/'))) continue
                        ComponentName.unflattenFromString(flat)?.let { icons.putIfAbsent(it, drawable) }
                    }
                    "iconback" -> images(backs)
                    "iconmask" -> images(masks)
                    "iconupon" -> images(overs)
                    "scale" -> scale = xml.getAttributeValue(null, "factor")?.toFloatOrNull()?.coerceIn(0.2f, 1.5f) ?: 1f
                }
            }
            return PackFilter(icons, backs, masks, overs, scale)
        }
    }
}

/** An installed icon pack. Used from background threads only. */
class IconPack private constructor(private val name: String, private val res: Resources, private val installed: () -> Set<String>) {
    private var known: Set<String> = emptySet()
    private var filter = PackFilter(emptyMap(), emptyList(), emptyList(), emptyList(), 1f)

    /** The pack's icon for an app, its frame around the app's own icon, or null if it has neither. */
    @Synchronized fun draw(component: ComponentName, own: Drawable, size: Int): Bitmap? {
        if (component.packageName !in known) load(installed() + component.packageName)
        filter.icons[component]?.let(::drawable)?.let { return Icons.original(it, size) }
        val pick = component.hashCode() and Int.MAX_VALUE
        fun image(from: List<String>) = if (from.isEmpty()) null else drawable(from[pick % from.size])
        val back = image(filter.backs) ?: return null
        val icon = Icons.bitmap(size) { c ->
            val inset = (size * (1 - filter.scale) / 2).toInt()
            with(Icons) { own.drawIn(c, inset, size - inset) }
            image(filter.masks)?.let { c.drawBitmap(Icons.original(it, size), 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }) }
        }
        return Icons.bitmap(size) { c ->
            with(Icons) {
                back.drawIn(c, 0, size)
                c.drawBitmap(icon, 0f, 0f, null)
                image(filter.overs)?.drawIn(c, 0, size)
            }
        }
    }

    private fun load(packages: Set<String>) {
        known = packages
        try {
            filter = open { PackFilter.parse(it) { pkg -> pkg in packages } } ?: filter
        } catch (e: XmlPullParserException) {
            Log.w("znbed", "Can't read icon pack $name", e)
        } catch (e: IOException) {
            Log.w("znbed", "Can't read icon pack $name", e)
        }
    }

    /** Packs keep the list in res/xml or in assets. */
    private fun <T> open(read: (XmlPullParser) -> T): T? {
        @Suppress("DiscouragedApi") val id = res.getIdentifier("appfilter", "xml", name)
        if (id != 0) return res.getXml(id).use(read)
        return res.assets.open("appfilter.xml").use { stream -> read(Xml.newPullParser().apply { setInput(stream, null) }) }
    }

    @Suppress("DiscouragedApi")
    private fun drawable(image: String): Drawable? = try {
        res.getIdentifier(image, "drawable", name).takeIf { it != 0 }?.let { res.getDrawable(it, null) }
    } catch (_: Resources.NotFoundException) {
        null
    }

    companion object {
        /** Null if the pack isn't installed. The version makes cached icons refresh when it updates. */
        fun open(context: Context, name: String, installed: () -> Set<String>): Pair<IconPack, Long>? = try {
            val pm = context.packageManager
            IconPack(name, pm.getResourcesForApplication(name), installed) to pm.getPackageInfo(name, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
}
