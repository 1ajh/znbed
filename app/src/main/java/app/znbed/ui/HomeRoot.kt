package app.znbed.ui

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Spots a clear vertical swipe on home. Anything ambiguous stays an ordinary touch. */
class HomeRoot(context: Context) : FrameLayout(context) {
    var swipesEnabled: () -> Boolean = { false }
    /** Whether something under the finger scrolls by itself. */
    var scrollsAt: (x: Int, y: Int) -> Boolean = { _, _ -> false }
    var onSwipeUp: () -> Unit = {}
    var onSwipeDown: () -> Unit = {}

    private val distance = ViewConfiguration.get(context).scaledTouchSlop * 3
    private var x = 0f
    private var y = 0f
    private var leaveIt = false

    init {
        // A second finger can't press something else while the first is on the rail.
        isMotionEventSplittingEnabled = false
        clipChildren = false // the letter preview is drawn beside the rail, outside it
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; leaveIt = scrollsAt(e.x.toInt(), e.y.toInt()) }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - y
                if (!leaveIt && swipesEnabled() && abs(dy) > distance && abs(dy) > 2 * abs(e.x - x)) {
                    if (dy < 0) onSwipeUp() else onSwipeDown()
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent) = true
}
