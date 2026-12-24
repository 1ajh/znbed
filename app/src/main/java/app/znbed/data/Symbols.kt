package app.znbed.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds the symbol in any app icon, as a white picture that differs only in opacity. Apps that
 * ship a single-color symbol use it. For the rest, the symbol is whatever stands out from the
 * icon's own background.
 */
class Symbols private constructor(private val size: Int) {
    /** The outermost edge is left out: some phones draw a bright rim there around every icon. */
    private val inDisc = BooleanArray(size * size) { radius(it) <= 0.92f }
    private val discArea = inDisc.count { it }

    private fun radius(i: Int): Float {
        val c = (size - 1) / 2f
        return hypot(i % size - c, i / size - c) / (size / 2f)
    }

    private fun pixels(draw: (android.graphics.Canvas) -> Unit): IntArray {
        val b = Icons.bitmap(size, draw)
        return IntArray(size * size).also { b.getPixels(it, 0, size, 0, 0, size, size) }
    }

    private fun layer(d: Drawable?): (android.graphics.Canvas) -> Unit = { c ->
        val bleed = size / 4 // icon layers are drawn 25% past what you see, on each side
        d?.run { setBounds(-bleed, -bleed, size + bleed, size + bleed); draw(c) }
    }

    private fun find(icon: Drawable): FloatArray? {
        val adaptive = icon as? AdaptiveIconDrawable
        if (Build.VERSION.SDK_INT >= 33) adaptive?.monochrome?.let { own ->
            opacity(pixels(layer(own.mutate()))).takeIf(::sensible)?.let { return it }
        }
        if (adaptive != null) {
            val back = pixels(layer(adaptive.background))
            val whole = pixels { layer(adaptive.background)(it); layer(adaptive.foreground)(it) }
            val rim = average(whole) { radius(it) in 0.78f..0.9f }
            return standsOut(whole) { back[it] }.takeIfSensible()
                ?: standsOut(whole) { rim }.takeIfSensible()
                ?: opacity(pixels(layer(adaptive.foreground))).takeIfSensible()
        }
        val whole = pixels { icon.setBounds(0, 0, size, size); icon.draw(it) }
        val shape = opacity(whole)
        val step = max(1, size / 16)
        fun solid(x: Int, y: Int) = x in 0 until size && y in 0 until size && Color.alpha(whole[y * size + x]) > 128
        val edge = average(whole) { i ->
            val x = i % size
            val y = i / size
            fun inside(by: Int) = solid(x - by, y) && solid(x + by, y) && solid(x, y - by) && solid(x, y + by)
            inside(step) && !inside(2 * step) // past the rim, but not yet at the symbol
        }
        // An old-style icon is either a symbol on a plate, or a loose shape that is the symbol itself.
        val onPlate = standsOut(whole) { if (Color.alpha(whole[it]) > 128) edge else whole[it] }
        return if (shape.count { it > 0.5f } > shape.size * 0.55f) onPlate.takeIfSensible() ?: shape.takeIfSensible()
        else shape.takeIfSensible() ?: onPlate.takeIfSensible()
    }

    /** The symbol centered and at the same size as every other, whatever size its icon drew it. */
    private fun fit(mask: FloatArray, out: Int): Bitmap {
        val px = IntArray(mask.size) { if (inDisc[it]) Color.argb((mask[it] * 255).toInt(), 255, 255, 255) else 0 }
        val picture = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
        val used = mask.indices.filter { inDisc[it] && mask[it] > 0.4f }
        val left = used.minOf { it % size }
        val right = used.maxOf { it % size } + 1
        val top = used.minOf { it / size }
        val bottom = used.maxOf { it / size } + 1
        val w = (right - left).toFloat()
        val h = (bottom - top).toFloat()
        val scale = minOf(SIDE * out / max(w, h), DIAGONAL * out / hypot(w, h))
        return Icons.bitmap(out) { c ->
            c.translate(out / 2f, out / 2f)
            c.scale(scale, scale)
            c.drawBitmap(picture, -(left + right) / 2f, -(top + bottom) / 2f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
    }

    private fun FloatArray?.takeIfSensible() = this?.let(::withoutPlate)?.takeIf(::sensible)

    /** If what lies all around the symbol is evenly gray, it is the icon's plate, not part of the symbol. */
    private fun withoutPlate(mask: FloatArray): FloatArray {
        val around = mask.indices.filter { inDisc[it] && radius(it) > 0.82f }.map { mask[it] }.sorted()
        val plate = around[around.size / 2]
        if (plate !in 0.03f..0.7f || around.count { abs(it - plate) < 0.15f } < around.size * 0.8f) return mask
        return FloatArray(mask.size) { ((mask[it] - plate - 0.05f) / (0.95f - plate)).coerceIn(0f, 1f) }
    }

    /** Neither almost nothing nor a blob that fills the disc. */
    private fun sensible(mask: FloatArray) = mask.indices.count { inDisc[it] && mask[it] > 0.4f } in discArea / 50..discArea * 7 / 10

    private fun opacity(px: IntArray) = FloatArray(px.size) { Color.alpha(px[it]) / 255f }

    private fun average(px: IntArray, use: (Int) -> Boolean): Int {
        val sum = LongArray(3)
        var n = 0
        for (i in px.indices) if (use(i) && Color.alpha(px[i]) > 128) {
            sum[0] += Color.red(px[i]).toLong(); sum[1] += Color.green(px[i]).toLong(); sum[2] += Color.blue(px[i]).toLong(); n++
        }
        return if (n == 0) 0 else Color.rgb((sum[0] / n).toInt(), (sum[1] / n).toInt(), (sum[2] / n).toInt())
    }

    /** Opacity from how far each pixel is from its background. Different colors keep slightly different tones. */
    private fun standsOut(px: IntArray, back: (Int) -> Int): FloatArray? {
        val far = FloatArray(px.size) { distance(px[it], back(it)) }
        val sorted = far.filterIndexed { i, _ -> inDisc[i] }.sorted()
        val top = sorted[(sorted.size * 0.995f).toInt().coerceAtMost(sorted.lastIndex)]
        if (top < 16) return null
        // Symbols have edges. A photo or gradient fades instead, and would come out as a smear.
        if (far.indices.count { inDisc[it] && far[it] / top in 0.22f..0.48f } > discArea * 0.25f) return null
        return FloatArray(px.size) {
            val d = (far[it] / top).coerceAtMost(1f)
            val t = ((d - 0.2f) / 0.3f).coerceIn(0f, 1f) // drops shadows and faint texture
            t * t * (3 - 2 * t) * (0.5f + 0.5f * d)
        }
    }

    private fun distance(a: Int, b: Int): Float {
        fun part(c: Int, v: Int) = v * Color.alpha(c) / 255f
        val r = part(a, Color.red(a)) - part(b, Color.red(b))
        val g = part(a, Color.green(a)) - part(b, Color.green(b))
        val u = part(a, Color.blue(a)) - part(b, Color.blue(b))
        return max(sqrt(r * r + g * g + u * u), abs(Color.alpha(a) - Color.alpha(b)).toFloat())
    }

    companion object {
        /** Null if the icon has nothing that stands out, such as a photo or a plain color. */
        fun of(icon: Drawable, size: Int): Bitmap? = Symbols(size * 2).run { find(icon)?.let { fit(it, size) } }

        /** Share of the space a symbol takes, so all of them look equally big. */
        private const val SIDE = 0.78f
        private const val DIAGONAL = 0.96f
    }
}
