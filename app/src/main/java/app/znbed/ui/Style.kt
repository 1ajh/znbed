package app.znbed.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextClock
import android.widget.TextView
import app.znbed.data.Fonts
import app.znbed.data.Icons
import app.znbed.data.Look

/** A [Look] worked out in pixels for this screen. */
class Style(private val context: Context, val look: Look) {
    private val density = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val typeface: Typeface = Fonts.typeface(context, look.font, look.bold)
    val showsIcons = look.icons != Icons.NONE
    val icon = dp(look.spacing.icon)
    val textPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, look.text.row, context.resources.displayMetrics)

    /** How tall a line is compared to its text size. Fonts differ a lot here. */
    val lineRatio = Paint().run {
        typeface = this@Style.typeface
        textSize = 100f
        fontMetrics.let { (it.bottom - it.top) / 100f } * 1.05f
    }

    /** Grows with the phone's own font size setting, so big text is never cut off. */
    val row = maxOf(dp(look.spacing.row), (textPx * lineRatio).toInt() + dp(4))

    val faint = if (look.contrast) 0xFFE0E0E0.toInt() else 0xB3FFFFFF.toInt()
    val dimmed = if (look.contrast) 0.6f else 0.3f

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
        view.setTextColor(-1)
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
