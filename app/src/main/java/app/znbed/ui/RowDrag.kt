package app.znbed.ui

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hold a row, then move without letting go: it follows your finger and the others make room. */
class RowDrag(private val rows: LinearLayout, private val onStart: () -> Unit, private val onDrop: (from: Int, to: Int) -> Unit) : View.OnTouchListener {
    var active = false
        private set
    private val slop = ViewConfiguration.get(rows.context).scaledTouchSlop
    private var held: View? = null
    private var startY = 0f
    private var from = 0
    private var to = 0

    /** Call when a row has been held long enough. */
    fun hold(row: View) { if (rows.childCount > 1) held = row }

    @SuppressLint("ClickableViewAccessibility") // taps still go to the row; screen readers use the menu's Reorder
    override fun onTouch(row: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { startY = e.rawY; held = null }
            MotionEvent.ACTION_MOVE -> {
                if (held !== row) return false
                if (!active) {
                    if (abs(e.rawY - startY) < slop) return true
                    start(row)
                }
                follow(row, e.rawY - startY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                held = null
                if (active) {
                    stop(row, e.actionMasked == MotionEvent.ACTION_UP)
                    return true
                }
            }
        }
        return false
    }

    private fun start(row: View) {
        active = true
        from = rows.indexOfChild(row)
        to = from
        row.isPressed = false
        row.translationZ = 1f
        row.alpha = 0.7f
        onStart()
    }

    private fun follow(row: View, dy: Float) {
        val h = row.height.toFloat()
        row.translationY = dy.coerceIn(-from * h, (rows.childCount - 1 - from) * h)
        val next = from + (row.translationY / h).roundToInt()
        if (next == to) return
        to = next
        row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        for (i in 0 until rows.childCount) if (i != from) rows.getChildAt(i).animate().setDuration(120).translationY(
            when (i) { in from + 1..to -> -h; in to until from -> h; else -> 0f },
        )
    }

    private fun stop(row: View, dropped: Boolean) {
        active = false
        for (i in 0 until rows.childCount) rows.getChildAt(i).run { animate().cancel(); translationY = 0f }
        row.translationZ = 0f
        row.alpha = 1f
        onDrop(from, if (dropped) to else from)
    }
}
