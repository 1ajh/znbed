package app.znbed.data

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import java.io.IOException
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * One-color line icons for thousands of known apps, from Lawnicons (Apache License 2.0). tools/lawnicons.py makes the
 * file and describes it. Used from background threads only.
 */
class LineIcons(private val context: Context) {
    private var held = SoftReference<ByteBuffer>(null)

    /** Read when an icon has to be drawn, and let go again: finished icons are kept as pictures. */
    @Synchronized private fun file(): ByteBuffer? = held.get() ?: try {
        ByteBuffer.wrap(context.assets.open("line.bin").use { it.readBytes() }).also { held = SoftReference(it) }
    } catch (e: IOException) {
        Log.w("znbed", "No line icons", e)
        null
    }

    fun draw(app: ComponentName, size: Int): Bitmap? {
        val file = file() ?: return null
        val number = find(file, "${app.packageName}/${app.className}") ?: find(file, app.packageName) ?: return null
        return Icons.bitmap(size) { canvas ->
            canvas.scale(size / CANVAS, size / CANVAS)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            Reader(file, number).each { width, path ->
                paint.style = if (width == FILLED) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeWidth = width / 4f
                canvas.drawPath(path, paint)
            }
        }
    }

    private fun find(file: ByteBuffer, name: String): Int? {
        val want = MessageDigest.getInstance("SHA-1").digest(name.toByteArray())
        val keys = file.getInt(0)
        var low = 0
        var high = keys - 1
        while (low <= high) {
            val middle = (low + high) / 2
            val order = (0 until KEY).firstNotNullOfOrNull { i ->
                ((file.get(8 + middle * KEY + i).toInt() and 255) - (want[i].toInt() and 255)).takeIf { it != 0 }
            } ?: return file.getShort(8 + keys * KEY + middle * 2).toInt() and 0xFFFF
            if (order < 0) low = middle + 1 else high = middle - 1
        }
        return null
    }

    private class Reader(private val file: ByteBuffer, number: Int) {
        private var at: Int
        private val end: Int

        init {
            val lengths = 8 + file.getInt(0) * (KEY + 2)
            fun length(i: Int) = file.getShort(lengths + i * 2).toInt() and 0xFFFF
            at = lengths + file.getInt(4) * 2 + (0 until number).sumOf(::length)
            end = at + length(number)
        }

        private fun byte() = file.get(at++).toInt() and 255

        private fun number(): Int {
            var value = 0
            var shift = 0
            do { val b = byte(); value = value or ((b and 127) shl shift); shift += 7 } while (b > 127)
            return if (value and 1 == 0) value shr 1 else -(value + 1 shr 1)
        }

        fun each(use: (width: Int, Path) -> Unit) {
            while (at < end) {
                val width = byte()
                val path = Path()
                var x = 0f
                var y = 0f
                fun point() { x += number() / STEPS; y += number() / STEPS }
                while (true) when (byte()) {
                    MOVE -> { point(); path.moveTo(x, y) }
                    LINE -> { point(); path.lineTo(x, y) }
                    CURVE -> {
                        point(); val ax = x; val ay = y
                        point(); val bx = x; val by = y
                        point(); path.cubicTo(ax, ay, bx, by, x, y)
                    }
                    CLOSE -> path.close()
                    CIRCLE -> { point(); path.addCircle(x, y, number() / STEPS, Path.Direction.CW) }
                    else -> break
                }
                use(width, path)
            }
        }
    }

    companion object {
        private const val KEY = 5
        private const val CANVAS = 192f
        private const val STEPS = 2f
        private const val FILLED = 255
        private const val MOVE = 0
        private const val LINE = 1
        private const val CURVE = 2
        private const val CLOSE = 3
        private const val CIRCLE = 4
    }
}
