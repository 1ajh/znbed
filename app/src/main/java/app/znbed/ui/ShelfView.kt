package app.znbed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import app.znbed.R
import app.znbed.logic.Align
import app.znbed.logic.Limits
import app.znbed.logic.SHELF_COLUMNS
import app.znbed.logic.Tile
import app.znbed.logic.fitTile
import app.znbed.logic.placeTiles
import app.znbed.logic.tileWidth
import kotlin.math.abs
import kotlin.math.roundToInt

/** The widgets on home. Outside edit mode nothing here can move. */
@SuppressLint("ViewConstructor")
class ShelfView(context: Context, private val style: Style, private val create: (Tile) -> View) : ViewGroup(context) {
    var limits: (Tile) -> Limits = { Limits() }

    /** A widget's inside has a new size, in dp. */
    var onSize: (id: Int, w: Float, h: Float) -> Unit = { _, _, _ -> }
    var onHold: (id: Int) -> Unit = {}
    var onSelect: (id: Int?) -> Unit = {}
    var onResized: (Tile) -> Unit = {}

    var editing = false
        set(value) { field = value; if (!value) resizing = false; invalidate() }
    var selected: Int? = null
        set(value) { field = value; invalidate() }

    var tiles: List<Tile> = emptyList()
        private set
    private var align = Align.LEFT
    private val frames = HashMap<Int, TileFrame>()
    private val sent = HashMap<Int, Pair<Int, Int>>()
    private val density = resources.displayMetrics.density
    private var resizing = false
    private var grabX = 0f
    private var grabY = 0f
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; strokeWidth = 2 * density }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
    }

    val widthDp get() = (width - paddingLeft - paddingRight) / density
    val roomDp get() = (height - paddingTop - paddingBottom) / density
    fun frame(id: Int): View? = frames[id]

    fun submit(next: List<Tile>, side: Align) {
        val ids = next.mapTo(HashSet()) { it.id }
        frames.keys.filter { it !in ids }.forEach { removeView(frames.remove(it)); sent.remove(it) }
        next.forEach { t ->
            val frame = frames.getOrPut(t.id) { TileFrame(context, create(t)).also { addView(it); describe(it, t.id) } }
            frame.restyle(t)
        }
        tiles = next
        align = side
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        place { frame, box ->
            frame.measure(MeasureSpec.makeMeasureSpec(box.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(box.height(), MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        place { frame, box -> frame.layout(box.left, box.top, box.right, box.bottom) }
        if (!resizing) reportSizes()
    }

    private fun place(use: (TileFrame, Rect) -> Unit) {
        val w = (measuredWidth - paddingLeft - paddingRight) / density
        val h = (measuredHeight - paddingTop - paddingBottom) / density
        val boxes = placeTiles(tiles, w, h, GAP, align) { limits(it).minHeight }
        for (t in tiles) {
            val frame = frames.getValue(t.id)
            val b = boxes[t.id]
            frame.visibility = if (b == null) View.INVISIBLE else View.VISIBLE
            if (b == null) continue
            val x = paddingLeft + (b.x * density).roundToInt()
            val y = paddingTop + (b.y * density).roundToInt()
            use(frame, Rect(x, y, x + (b.w * density).roundToInt(), y + (b.h * density).roundToInt()))
        }
    }

    private fun reportSizes() = tiles.forEach { t ->
        val f = frames.getValue(t.id)
        if (f.visibility != View.VISIBLE) return@forEach
        val size = (f.width - f.paddingLeft - f.paddingRight) to (f.height - f.paddingTop - f.paddingBottom)
        if (size.first > 0 && size.second > 0 && sent.put(t.id, size) != size) {
            post { onSize(t.id, size.first / density, size.second / density) }
        }
    }

    // --- editing ---

    override fun onInterceptTouchEvent(e: MotionEvent) = editing

    private fun hit(x: Float, y: Float) = tiles.find { t ->
        val f = frames.getValue(t.id)
        f.visibility == View.VISIBLE && x >= f.left && x <= f.right && y >= f.top && y <= f.bottom
    }?.id

    @SuppressLint("ClickableViewAccessibility") // screen readers get actions on each tile instead
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val f = selected?.let(frames::get)
                val reach = 28 * density
                if (f != null && abs(e.x - f.right) < reach && abs(e.y - f.bottom) < reach) {
                    resizing = true
                    grabX = f.right - e.x
                    grabY = f.bottom - e.y
                    parent.requestDisallowInterceptTouchEvent(true)
                } else {
                    hit(e.x, e.y).let { selected = it; onSelect(it) }
                }
            }
            MotionEvent.ACTION_MOVE -> if (resizing) resizeTo(e.x + grabX, e.y + grabY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (resizing) {
                resizing = false
                tiles.find { it.id == selected }?.let(onResized)
                requestLayout() // now tell the widget its final size
            }
        }
        return true
    }

    private fun resizeTo(x: Float, y: Float) {
        val tile = tiles.find { it.id == selected } ?: return
        val f = frames.getValue(tile.id)
        val wide = (x - f.left) / density
        val cols = (1..SHELF_COLUMNS).minBy { abs(tileWidth(it, widthDp, GAP) - wide) }
        resize(tile.copy(cols = cols, height = ((y - f.top) / density / STEP).roundToInt() * STEP))
    }

    /** Applies the nearest size the widget supports and home has room for. */
    private fun resize(wanted: Tile): Boolean {
        val fitted = fitTile(wanted, { t -> tiles.map { if (it.id == t.id) t else it } }, limits(wanted), roomDp, GAP) ?: return false
        if (fitted in tiles) return false
        submit(tiles.map { if (it.id == fitted.id) fitted else it }, align)
        return true
    }

    /** What the corner handle does, for screen readers. */
    private fun describe(frame: View, id: Int) {
        fun action(label: Int, change: (Tile) -> Tile) = ViewCompat.addAccessibilityAction(frame, context.getString(label)) { _, _ ->
            val tile = tiles.find { it.id == id }
            (tile != null && resize(change(tile))).also { if (it) onResized(tiles.first { t -> t.id == id }) }
        }
        action(R.string.wider) { it.copy(cols = it.cols + 1) }
        action(R.string.narrower) { it.copy(cols = it.cols - 1) }
        action(R.string.taller) { it.copy(height = it.height + 24) }
        action(R.string.shorter) { it.copy(height = it.height - 24) }
        ViewCompat.addAccessibilityAction(frame, context.getString(R.string.edit)) { _, _ -> onHold(id); true }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!editing) return
        tiles.forEach { t ->
            val f = frames.getValue(t.id)
            if (f.visibility != View.VISIBLE) return@forEach
            line.style = Paint.Style.STROKE
            line.alpha = if (t.id == selected) 255 else 80
            val r = RADIUS * density
            canvas.drawRoundRect(f.left.toFloat(), f.top.toFloat(), f.right.toFloat(), f.bottom.toFloat(), r, r, line)
            if (t.id == selected) {
                line.style = Paint.Style.FILL
                canvas.drawCircle(f.right.toFloat() - 4 * density, f.bottom.toFloat() - 4 * density, 9 * density, line)
            }
        }
    }

    /** True if a widget under this point scrolls by itself, so home shouldn't take the swipe. */
    fun scrollsAt(windowX: Int, windowY: Int): Boolean {
        val at = IntArray(2)
        fun check(v: View): Boolean {
            if (!v.isShown) return false
            v.getLocationInWindow(at)
            if (windowX !in at[0]..at[0] + v.width || windowY !in at[1]..at[1] + v.height) return false
            if (v.canScrollVertically(1) || v.canScrollVertically(-1)) return true
            return v is ViewGroup && (0 until v.childCount).any { check(v.getChildAt(it)) }
        }
        return check(this)
    }

    /** Holds one widget: its frame, and the long press that starts editing. */
    private inner class TileFrame(context: Context, content: View) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var x = 0f
        private var y = 0f
        private var held = false
        private val hold = Runnable {
            held = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            tiles.find { frames[it.id] === this }?.let { onHold(it.id) }
        }

        init { addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

        fun restyle(t: Tile) {
            val pad = if (t.pad) (10 * density).toInt() else 0
            setPadding(pad, pad, pad, pad)
            background = Style.rounded(context, if (t.card) Style.SURFACE else 0, if (t.round) RADIUS else 0)
            clipToOutline = t.round
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, RADIUS * density)
            }
            if (t.mono) setLayerType(LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = GRAY }) else setLayerType(LAYER_TYPE_NONE, null)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            watch(e)
            return held
        }

        @SuppressLint("ClickableViewAccessibility") // holding is also an accessibility action
        override fun onTouchEvent(e: MotionEvent): Boolean {
            watch(e)
            return true
        }

        private fun watch(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.x; y = e.y; held = false
                    removeCallbacks(hold)
                    postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (abs(e.x - x) > slop || abs(e.y - y) > slop) removeCallbacks(hold)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(hold)
            }
        }

        /** The widget started scrolling, so this is no longer a hold. */
        override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
            if (disallow) removeCallbacks(hold)
            super.requestDisallowInterceptTouchEvent(disallow)
        }
    }

    companion object {
        const val GAP = 8f
        private const val STEP = 8
        private const val RADIUS = 16
        private val GRAY = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
}
