package app.znbed.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.widget.TextClock
import android.widget.TextView
import app.znbed.data.Fonts
import app.znbed.data.Look
import app.znbed.logic.MAX_PINS

/** A [Look] worked out in pixels for this screen. */
class Style(private val context: Context, val look: Look) {
    private val density = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val typeface: Typeface = Fonts.typeface(context, look.font)
    val icon = dp(look.spacing.icon)
    val row = dp(look.spacing.row)

    /** Eight pins, the clock and the search bar always fit, because home never scrolls. */
    val homeRow = dp(((context.resources.configuration.screenHeightDp - 320) / MAX_PINS).coerceIn(40, look.spacing.row))

    /** Everything lines up on this margin; the other side leaves room for the rail. */
    val left = dp(if (look.railLeft) RAIL_DP + MARGIN_DP else MARGIN_DP)
    val right = dp(if (look.railLeft) MARGIN_DP else RAIL_DP + 8)

    fun text(sp: Float) = TextView(context).also { apply(it, sp) }

    fun clock(sp: Float, h12: String, h24: String) = TextClock(context).also {
        apply(it, sp)
        it.format12Hour = h12
        it.format24Hour = h24
    }

    fun apply(view: TextView, sp: Float) {
        view.setTextColor(-1)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        view.typeface = typeface
    }

    companion object {
        const val RAIL_DP = 48
        const val MARGIN_DP = 28
        const val SURFACE = 0xFF1C1C1C.toInt()

        fun rounded(context: Context, color: Int, radiusDp: Int, stroke: Int = 0) = GradientDrawable().apply {
            val d = context.resources.displayMetrics.density
            setColor(color)
            cornerRadius = radiusDp * d
            if (stroke != 0) setStroke((2 * d).toInt(), stroke)
        }
    }
}
