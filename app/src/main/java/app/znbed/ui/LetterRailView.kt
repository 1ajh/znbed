package app.znbed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.SeekBar
import app.znbed.R
import app.znbed.data.Backdrop
import app.znbed.logic.OTHER
import app.znbed.logic.RailSelector
import app.znbed.logic.railBox
import kotlin.math.max
import kotlin.math.min

const val HOME_LETTER = '★'

/**
 * The letter strip. It only ever reports letters: nothing here can open an app. The preview is
 * drawn outside this view's bounds, beside the finger, so the parent must not clip children.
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
            stateDescription = value?.let(::spoken)
            invalidate()
        }

    var isHeld = false
        private set
    private var releasedAt = -TAP_GUARD_MS

    /** True while the rail is held and just after, when a stray tap is most likely. */
    val blocksTaps get() = isHeld || SystemClock.uptimeMillis() - releasedAt < TAP_GUARD_MS

    private val density = resources.displayMetrics.density
    private val slack = 24 * density

    /**
     * A thumb swings in an arc, so it drifts inward on a long slide. Only a deliberate move
     * towards the middle of the screen locks the letter.
     */
    private val lockAt = max(120 * density, resources.displayMetrics.widthPixels * 0.42f)
    private val selector = RailSelector()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = this@LetterRailView.style.typeface
        if (this@LetterRailView.style.look.backdrop == Backdrop.WALLPAPER) setShadowLayer(6 * resources.displayMetrics.density, 0f, 0f, 0xB0000000.toInt())
    }
    private var pointer = -1
    private var fingerX = 0f
    private var fingerY = 0f
    private var top = 0f
    private var row = 1f

    init {
        contentDescription = context.getString(R.string.rail)
        isFocusable = true
        isHapticFeedbackEnabled = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = measureRows()

    private fun measureRows() {
        val box = railBox(height.toFloat(), letters.size, 26 * density, style.look.railHeight.gap * density)
        top = box.top
        row = box.row
        // With gesture navigation, keep the system's back swipe off the strip.
        systemGestureExclusionRects = listOf(Rect(0, top.toInt(), width, (top + row * letters.size).toInt()))
    }

    /** How far a touch is from the screen edge the rail sits on. */
    private fun inward(x: Float) = if (style.look.railLeft) x else width - x

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (e.y < top - slack || e.y > top + row * letters.size + slack) return false
                parent.requestDisallowInterceptTouchEvent(true)
                pointer = e.getPointerId(0)
                isHeld = true
                fingerX = e.x
                fingerY = e.y
                choose(selector.start((e.y - top) / row, letters.size))
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(pointer)
                if (!isHeld || i < 0) return true
                val locked = inward(e.getX(i)) > lockAt
                if (!locked) {
                    fingerX = e.getX(i)
                    fingerY = e.getY(i)
                }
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

    // --- screen readers: a slider you step through letter by letter ---

    private fun spoken(letter: Char): String = when (letter) {
        HOME_LETTER -> context.getString(R.string.home)
        OTHER -> context.getString(R.string.other_letters)
        else -> letter.toString()
    }

    override fun getAccessibilityClassName(): CharSequence = SeekBar::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val at = letters.indexOf(selected).coerceAtLeast(0)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f, (letters.size - 1).toFloat(), at.toFloat(),
        )
        if (at < letters.lastIndex) info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (at > 0) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val step = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return super.performAccessibilityAction(action, arguments)
        }
        val next = letters.indexOf(selected).coerceAtLeast(0) + step
        if (next !in letters.indices) return false
        choose(next)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val center = (if (style.look.railLeft) CENTER_DP * density else width - CENTER_DP * density)
        val sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics)
        paint.textSize = min(sp, row * 0.82f)
        val drop = -(paint.ascent() + paint.descent()) / 2
        letters.forEachIndexed { i, c ->
            paint.color = if (selected == null || c == selected) style.ink else style.faint
            canvas.drawText(c.toString(), center, top + row * (i + 0.5f) + drop, paint)
        }
        val letter = selected
        if (isHeld && letter != null) {
            val r = 38 * density
            val away = 92 * density // clear of the thumb, wherever it has drifted
            val cx = if (style.look.railLeft) max(fingerX, center) + away else min(fingerX, center) - away
            val cy = fingerY.coerceIn(r, (height - r).coerceAtLeast(r))
            paint.color = BUBBLE
            canvas.drawCircle(cx, cy, r, paint)
            paint.color = style.ink
            paint.textSize = 40 * density
            canvas.drawText(letter.toString(), cx, cy - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    companion object {
        const val TAP_GUARD_MS = 150L
        const val CENTER_DP = 30
        private const val BUBBLE = 0xFF333333.toInt()
    }
}
