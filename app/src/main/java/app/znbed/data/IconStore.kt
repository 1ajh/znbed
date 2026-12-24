package app.znbed.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import app.znbed.logic.AppEntry
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Icons at exactly the size drawn: memory first, then disk, then the system. */
class IconStore(private val context: Context, private val source: AppSource, private val sizePx: Int) {
    private val dir = File(context.cacheDir, "icons").apply { mkdirs() }
    private val main = Handler(Looper.getMainLooper())
    private val now: Executor = Executors.newSingleThreadExecutor()
    private val later: Executor = Executors.newSingleThreadExecutor { r ->
        Thread(r).apply { priority = Thread.MIN_PRIORITY }
    }
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = sizePx * sizePx * 4
    }

    fun ready(app: AppEntry): Bitmap? = memory.get(id(app))

    fun load(app: AppEntry, done: (Bitmap) -> Unit) = now.execute {
        fetch(app)?.let { bitmap -> main.post { done(bitmap) } }
    }

    /** Warms memory at low priority so sliding the rail never waits for icons. */
    fun preload(apps: List<AppEntry>) = apps.forEach { app -> later.execute { fetch(app) } }

    private fun id(app: AppEntry) = "${app.key}|${app.iconVersion}"

    private fun fetch(app: AppEntry): Bitmap? = ready(app) ?: try {
        val prefix = Integer.toHexString(app.key.hashCode()) + "-"
        val file = File(dir, "$prefix${app.iconVersion}-$sizePx.png")
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
        (BitmapFactory.decodeFile(file.path, options) ?: draw(app, prefix, file))?.also { memory.put(id(app), it) }
    } catch (e: RuntimeException) {
        Log.w("znbed", "No icon for ${app.key}", e)
        null
    }

    private fun draw(app: AppEntry, prefix: String, file: File): Bitmap? {
        val ref = source.ref(app.key) ?: return null
        val info = source.launcherApps.resolveActivity(Intent().setComponent(ref.component), ref.user)
        val drawable = info?.getBadgedIcon(0) ?: return null
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(Canvas(bitmap))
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
