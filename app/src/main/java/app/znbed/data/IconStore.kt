package app.znbed.data

import android.content.Context
import android.content.Intent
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
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
        (BitmapFactory.decodeFile(file.path, options) ?: draw(app, prefix, file))?.also { memory.put(id(app), it) }
    } catch (e: RuntimeException) {
        Log.w("znbed", "No icon for ${app.key}", e)
        null
    }

    private fun draw(app: AppEntry, prefix: String, file: File): Bitmap? {
        val ref = source.ref(app.key) ?: return null
        val own = source.launcherApps.resolveActivity(Intent().setComponent(ref.component), ref.user)?.getIcon(0) ?: return null
        val plain = when {
            look == Icons.ORIGINAL -> Icons.original(own, sizePx)
            else -> pack?.first?.draw(ref.component, own, sizePx) ?: Icons.calm(own, sizePx, app.label)
        }
        // Work apps keep their badge in every style.
        val bitmap = if (ref.user == Process.myUserHandle()) plain else
            Icons.original(context.packageManager.getUserBadgedIcon(BitmapDrawable(context.resources, plain), ref.user), sizePx)
        dir.listFiles { f -> f.name.startsWith(prefix) }?.forEach { it.delete() }
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: IOException) {
            file.delete()
            Log.w("znbed", "Couldn't cache an icon", e)
        }
        return bitmap.copy(Bitmap.Config.HARDWARE, false) ?: bitmap
    }
}
