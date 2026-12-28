package app.znbed.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.util.LruCache
import app.znbed.logic.AppEntry
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Icons in one style at exactly the size drawn: memory first, then disk, then the system. */
class IconStore(
    private val context: Context, private val source: AppSource,
    val sizePx: Int, val look: String, installed: () -> Set<String>,
) {
    private val dir = File(context.cacheDir, "icons").apply { mkdirs() }
    private val main = Handler(Looper.getMainLooper())
    private val now = Executors.newSingleThreadExecutor()
    private val later = Executors.newSingleThreadExecutor { r -> Thread(r).apply { priority = Thread.MIN_PRIORITY } }
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = sizePx * sizePx * 4
    }

    /** A pack that was uninstalled falls back to calm icons. */
    private val pack by lazy { if (look.startsWith(Icons.PACK)) IconPack.open(context, look.removePrefix(Icons.PACK), installed) else null }
    private val lines by lazy { LineIcons(context) }
    private val style by lazy { Integer.toHexString("$look${pack?.second}|${Icons.DRAWING}".hashCode()) }

    fun ready(app: AppEntry): Bitmap? = memory.get(id(app))

    fun load(app: AppEntry, done: (Bitmap) -> Unit) = now.execute {
        fetch(app)?.let { bitmap -> main.post { done(bitmap) } }
    }

    /** Warms memory at low priority so sliding the rail never waits for icons. */
    fun preload(apps: List<AppEntry>) = apps.forEach { app -> later.execute { fetch(app) } }

    /** Call when another store replaces this one. */
    fun close() {
        now.shutdown()
        later.shutdownNow()
    }

    private fun id(app: AppEntry) = "${app.key}|${app.iconVersion}"

    private fun fetch(app: AppEntry): Bitmap? = ready(app) ?: try {
        val prefix = Integer.toHexString(app.key.hashCode()) + "-"
        val file = File(dir, "$prefix${app.iconVersion}-$sizePx-$style.png")
        // Ordinary bitmaps: a graphics buffer for each small icon costs more than it saves, just when home first draws.
        (BitmapFactory.decodeFile(file.path) ?: draw(app, prefix, file))?.also { memory.put(id(app), it); it.prepareToDraw() }
    } catch (e: RuntimeException) {
        Log.w("znbed", "No icon for ${app.key}", e)
        null
    }

    private fun draw(app: AppEntry, prefix: String, file: File): Bitmap? {
        val user = source.user(app.key) ?: return null
        val own = source.icon(app.key) ?: return null
        val component = source.ref(app.key)?.component
        val line = { component?.let { lines.draw(it, sizePx) } }
        // Only the original style should follow an icon theme set for the whole phone.
        val calm = { Icons.calm(source.plainIcon(app.key) ?: own, sizePx, app.label, line) }
        val plain = when {
            look == Icons.ORIGINAL -> Icons.original(own, sizePx)
            look == Icons.LINES -> line() ?: calm()
            else -> component?.let { pack?.first?.draw(it, own, sizePx) } ?: calm()
        }
        // Work apps keep their badge in every style.
        val bitmap = if (user == Process.myUserHandle()) plain else
            Icons.original(context.packageManager.getUserBadgedIcon(BitmapDrawable(context.resources, plain), user), sizePx)
        dir.listFiles { f -> f.name.startsWith(prefix) }?.forEach { it.delete() }
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: IOException) {
            file.delete()
            Log.w("znbed", "Couldn't cache an icon", e)
        }
        return bitmap
    }
}
