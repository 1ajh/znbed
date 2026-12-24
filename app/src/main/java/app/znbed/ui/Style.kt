package app.znbed.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextClock
import android.widget.TextView
import app.znbed.data.Backdrop
import app.znbed.data.Fonts
import app.znbed.data.Icons
import app.znbed.data.Ink
import app.znbed.data.Look

/** A [Look] worked out in pixels for this screen. */
class Style(private val context: Context, val look: Look) {
    private val density = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val typeface: Typeface = Fonts.typeface(context, look.font, look.bold)
    val showsIcons = look.icons != Icons.NONE
    val icon = dp(look.spacing.icon)

    /** Calm and line icons are white, so multiplying gives them the text color. */
    val iconTint = if (look.ink == Ink.WHITE || look.icons != Icons.CALM && look.icons != Icons.LINES) null else PorterDuffColorFilter(look.ink.color, PorterDuff.Mode.MULTIPLY)
    val textPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, look.text.row, context.resources.displayMetrics)

    /** How tall a line is compared to its text size. Fonts differ a lot here. */
    val lineRatio = Paint().run {
        typeface = this@Style.typeface
        textSize = 100f
        fontMetrics.let { (it.bottom - it.top) / 100f } * 1.05f
    }

    /** Grows with the phone's own font size setting, so big text is never cut off. */
    val row = maxOf(dp(look.spacing.row), (textPx * lineRatio).toInt() + dp(4))

    val ink = look.ink.color
    val faint = (if (look.contrast) 0xE6000000.toInt() else 0xB3000000.toInt()) or (ink and 0xFFFFFF)
    val dimmed = if (look.contrast) 0.6f else 0.3f

    /** What covers the wallpaper, if you show it. */
    val scrim = when (look.backdrop) {
        Backdrop.BLACK -> 0xFF000000.toInt()
        Backdrop.DIMMED -> 0xA6000000.toInt()
        Backdrop.WALLPAPER -> 0
    }

    /** Everything lines up on this margin; the other side leaves room for the rail. */
    val left = dp(if (look.railLeft) RAIL_DP + MARGIN_DP else MARGIN_DP)
    val right = dp(if (look.railLeft) MARGIN_DP else RAIL_DP + 8)

    fun text(sp: Float) = TextView(context).also { apply(it, sp) }

    fun clock(sp: Float, h12: String, h24: String) = TextClock(context).also {
        apply(it, sp)
        // The clock is big already: past this size it would push your apps off a small screen.
        if (it.textSize > dp(MAX_CLOCK_DP)) it.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(MAX_CLOCK_DP).toFloat())
        it.maxLines = 1
        it.format12Hour = h12
        it.format24Hour = h24
    }

    fun apply(view: TextView, sp: Float) {
        view.setTextColor(ink)
        // Text straight on a photo needs an edge of its own.
        if (look.backdrop == Backdrop.WALLPAPER) view.setShadowLayer(5 * density, 0f, 0f, 0xE6000000.toInt())
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        view.typeface = typeface
    }

    companion object {
        const val RAIL_DP = 56
        const val MARGIN_DP = 28
        private const val MAX_CLOCK_DP = 88
        const val SURFACE = 0xFF1C1C1C.toInt()

        /** Shows where you pressed. */
        fun touchable(view: View) {
            val out = TypedValue()
            view.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
            view.foreground = view.context.getDrawable(out.resourceId)
        }

        fun rounded(context: Context, color: Int, radiusDp: Int, stroke: Int = 0) = GradientDrawable().apply {
            val d = context.resources.displayMetrics.density
            setColor(color)
            cornerRadius = radiusDp * d
            if (stroke != 0) setStroke((2 * d).toInt(), stroke)
        }
    }
}
