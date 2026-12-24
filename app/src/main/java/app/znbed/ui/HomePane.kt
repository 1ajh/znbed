package app.znbed.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.LinearLayout

/**
 * Home never scrolls, so [rows] share whatever height the rest leaves. They only shrink when
 * they have to: many pins together with large text or a small screen.
 */
class HomePane(context: Context, private val style: Style) : LinearLayout(context) {
    val rows = LinearLayout(context).apply { orientation = VERTICAL }
    lateinit var filler: View

    init { orientation = VERTICAL }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        if (rows.childCount == 0) return
        var used = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v === rows || v === filler || v.visibility == View.GONE) continue
            val m = v.layoutParams as MarginLayoutParams
            used += v.measuredHeight + m.topMargin + m.bottomMargin
        }
        val height = minOf(style.row, (measuredHeight - used) / rows.childCount).coerceAtLeast(1)
        var changed = false
        for (i in 0 until rows.childCount) changed = (rows.getChildAt(i) as AppRow).fit(height) || changed
        if (changed) {
            rows.forceLayout()
            super.onMeasure(widthSpec, heightSpec)
        }
    }
}
