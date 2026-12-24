package app.znbed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import app.znbed.R
import app.znbed.logic.RailSelector
import kotlin.math.min

const val HOME_LETTER = '★'

/**
 * The letter strip. The view is wider than the strip so the preview can be drawn beside the
 * finger, but only touches that begin on the strip are taken. It only ever reports letters:
 * nothing here can open an app.
 */
class LetterRailView(context: Context, private val style: Style) : View(context) {
    var letters: List<Char> = listOf(HOME_LETTER)
        set(value) {
            if (field != value) {
                field = value
                measureRows()
                invalidate()
            }
        }
    var onLetter: (Char) -> Unit = {}
    var onRelease: () -> Unit = {}
    var selected: Char? = null
        set(value) {
            field = value
            invalidate()
        }

    var isHeld = false
        private set
    private var releasedAt = -TAP_GUARD_MS

    /** True while the rail is held and just after, when a stray tap is most likely. */
    val blocksTaps get() = isHeld || SystemClock.uptimeMillis() - releasedAt < TAP_GUARD_MS

    private val density = resources.displayMetrics.density
    private val strip = Style.RAIL_DP * density
    private val lockDistance = 24 * density
    private val slack = 16 * density
    private val selector = RailSelector()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = this@LetterRailView.style.typeface }
    private var pointer = -1
    private var fingerY = 0f
    private var top = 0f
    private var row = 1f

    init {
        contentDescription = context.getString(R.string.rail)
        isClickable = true
        isHapticFeedbackEnabled = true
    }

    /** Screen readers activate the rail with a click: open the list at the first letter. */
    override fun performClick(): Boolean {
        super.performClick()
        letters.firstOrNull { it != HOME_LETTER }?.let(onLetter)
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        measureRows()
        // With gesture navigation, keep the system's back swipe off the strip.
        val x = if (style.look.railLeft) 0 else (w - strip).toInt()
        systemGestureExclusionRects = listOf(Rect(x, top.toInt(), x + strip.toInt(), h))
    }

    /** How far a touch is from the screen edge the rail sits on. */
    private fun inward(x: Float) = if (style.look.railLeft) x else width - x
    private fun fromEdge(distance: Float) = if (style.look.railLeft) distance else width - distance

    /** Anchored to the bottom, where a thumb reaches. */
    private fun measureRows() {
        val room = height * 0.64f
        row = min(26 * density, room / letters.size)
        top = height - 16 * density - row * letters.size
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (inward(e.x) > strip || e.y < top - slack) return false
                parent.requestDisallowInterceptTouchEvent(true)
                pointer = e.getPointerId(0)
                isHeld = true
                fingerY = e.y
                choose(selector.start((e.y - top) / row, letters.size))
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(pointer)
                if (!isHeld || i < 0) return true
                val locked = inward(e.getX(i)) > strip + lockDistance
                if (!locked) fingerY = e.getY(i)
                choose(selector.move((e.getY(i) - top) / row, locked))
                invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == pointer) release()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private fun choose(index: Int) {
        val letter = letters.getOrNull(index) ?: return
        if (letter == selected) return
        selected = letter
        if (style.look.haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onLetter(letter)
    }

    private fun release() {
        if (!isHeld) return
        isHeld = false
        pointer = -1
        releasedAt = SystemClock.uptimeMillis()
        invalidate()
        onRelease()
    }

    override fun onDraw(canvas: Canvas) {
        val x = fromEdge(strip / 2)
        paint.textSize = min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics), row * 0.8f)
        val drop = -(paint.ascent() + paint.descent()) / 2
        letters.forEachIndexed { i, c ->
            paint.color = if (selected == null || c == selected) Color.WHITE else DIM
            canvas.drawText(c.toString(), x, top + row * (i + 0.5f) + drop, paint)
        }
        val letter = selected
        if (isHeld && letter != null) {
            val r = 36 * density
            val cx = fromEdge(strip + lockDistance + r)
            val cy = fingerY.coerceIn(r, (height - r).coerceAtLeast(r))
            paint.color = BUBBLE
            canvas.drawCircle(cx, cy, r, paint)
            paint.color = Color.WHITE
            paint.textSize = 36 * density
            canvas.drawText(letter.toString(), cx, cy - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    companion object {
        const val TAP_GUARD_MS = 150L
        private const val DIM = 0x80FFFFFF.toInt()
        private const val BUBBLE = 0xFF2A2A2A.toInt()
    }
}
