package app.znbed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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
import app.znbed.logic.Tile
import app.znbed.logic.fitTile
import app.znbed.logic.moveUnit
import app.znbed.logic.nearestCols
import app.znbed.logic.placeTiles
import app.znbed.logic.tileWidth
import app.znbed.logic.unitOf
import app.znbed.logic.units
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The widgets on home. Outside edit mode nothing here can move. */
@SuppressLint("ViewConstructor")
class ShelfView(context: Context, private val style: Style, private val create: (Tile) -> View) : ViewGroup(context) {
    var limits: (Tile) -> Limits = { Limits() }

    /** A widget's inside has a new size, in dp. */
    var onSize: (id: Int, w: Float, h: Float) -> Unit = { _, _, _ -> }
    var onHold: (id: Int) -> Unit = {}
    var onSelect: (id: Int?) -> Unit = {}
    var onResized: (List<Tile>) -> Unit = {}

    /** Which tile of each stack is showing. */
    var fronts: MutableMap<Int, Int> = HashMap()

    var editing = false
        set(value) { field = value; if (!value) { resizing = false; dropDrag() }; invalidate() }
    var selected: Int? = null
        set(value) { field = value; invalidate() }

    var tiles: List<Tile> = emptyList()
        private set
    private var align = Align.LEFT
    private val frames = HashMap<Int, TileFrame>()
    private val sent = HashMap<Int, Pair<Int, Int>>()
    private val density = resources.displayMetrics.density
    private var resizing = false
    private var dragging: Int? = null
    private var dragX = 0f
    private var dragY = 0f
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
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
        units(next).forEach { u -> if (u.size > 1 && u.none { it.id == fronts[u[0].stack] }) fronts[u[0].stack] = u[0].id }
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
        dragging?.let(::follow)
        if (!resizing) reportSizes()
    }

    private fun place(use: (TileFrame, Rect) -> Unit) {
        val w = (measuredWidth - paddingLeft - paddingRight) / density
        val h = (measuredHeight - paddingTop - paddingBottom) / density
        val boxes = placeTiles(tiles, w, h, GAP, align) { t -> unitLimits(t).let { if (t.square) it.sides(w, GAP).first else it.minHeight } }
        placed.clear()
        for (unit in units(tiles)) {
            val b = boxes[unit[0].id]
            for (t in unit) {
                val frame = frames.getValue(t.id)
                // Everything in a stack is laid out, so the next one is ready before you swipe.
                frame.visibility = if (b != null && isFront(t)) View.VISIBLE else View.INVISIBLE
                if (b == null) continue
                placed += t.id
                val x = paddingLeft + (b.x * density).roundToInt()
                val y = paddingTop + (b.y * density).roundToInt()
                use(frame, Rect(x, y, x + (b.w * density).roundToInt(), y + (b.h * density).roundToInt()))
            }
        }
    }

    private val placed = HashSet<Int>()

    private fun isFront(t: Tile) = t.stack == 0 || fronts[t.stack] == t.id

    /** A stack is as flexible as its fussiest widget. */
    private fun unitLimits(tile: Tile): Limits = unitOf(tiles, tile.id).ifEmpty { listOf(tile) }.map(limits).reduce { a, b ->
        Limits(maxOf(a.minCols, b.minCols), maxOf(a.maxCols, b.maxCols), maxOf(a.minHeight, b.minHeight), maxOf(a.maxHeight, b.maxHeight),
            maxOf(a.sides(widthDp, GAP).first, b.sides(widthDp, GAP).first), maxOf(a.sides(widthDp, GAP).last, b.sides(widthDp, GAP).last))
    }

    /** Shows the next tile of a stack. False if [id] isn't stacked. */
    fun flip(id: Int, step: Int): Boolean {
        val unit = unitOf(tiles, id)
        if (unit.size < 2) return false
        val at = unit.indexOfFirst { isFront(it) }
        val next = unit[Math.floorMod(at + step, unit.size)]
        fronts[next.stack] = next.id
        frames.getValue(unit[at].id).visibility = View.INVISIBLE
        frames.getValue(next.id).apply {
            visibility = View.VISIBLE
            translationX = step * width * 0.25f
            alpha = 0f
            animate().translationX(0f).alpha(1f).setDuration(160).start()
        }
        if (editing) { selected = next.id; onSelect(next.id) }
        invalidate()
        return true
    }

    private fun reportSizes() = tiles.forEach { t ->
        val f = frames.getValue(t.id)
        if (t.id !in placed) return@forEach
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
                    downX = e.x
                    downY = e.y
                }
            }
            MotionEvent.ACTION_MOVE -> when {
                resizing -> resizeTo(e.x + grabX, e.y + grabY)
                dragging != null -> dragTo(e.x, e.y)
                selected != null && hypot(e.x - downX, e.y - downY) > slop -> {
                    val f = frames.getValue(selected!!)
                    grabX = f.left - downX
                    grabY = f.top - downY
                    dragging = selected
                    f.elevation = 8 * density
                    parent.requestDisallowInterceptTouchEvent(true)
                    dragTo(e.x, e.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (resizing || dragging != null) onResized(tiles)
                resizing = false
                dropDrag()
                requestLayout() // now tell the widget its final size
            }
        }
        return true
    }

    /** The tile follows the finger; the others make room as soon as it is over their place. */
    private fun dragTo(x: Float, y: Float) {
        val id = dragging ?: return
        dragX = x + grabX
        dragY = y + grabY
        val all = units(tiles)
        val from = all.indexOfFirst { u -> u.any { it.id == id } }
        val to = all.indexOfFirst { u ->
            val f = frames.getValue(u[0].id)
            u[0].id in placed && x >= f.left && x <= f.right && y >= f.top && y <= f.bottom
        }
        if (to >= 0 && to != from) submit(moveUnit(tiles, id, to - from), align)
        follow(id)
        invalidate()
    }

    private fun follow(id: Int) = frames[id]?.run { translationX = dragX - left; translationY = dragY - top }

    private fun dropDrag() {
        dragging?.let(frames::get)?.run { elevation = 0f; animate().translationX(0f).translationY(0f).setDuration(120).withEndAction { this@ShelfView.invalidate() }.start() }
        dragging = null
    }

    private fun resizeTo(x: Float, y: Float) {
        val tile = tiles.find { it.id == selected } ?: return
        val f = frames.getValue(tile.id)
        val wide = (x - f.left) / density
        val high = (y - f.top) / density
        // A square follows whichever way the finger went further.
        if (tile.square) resize(tile.copy(height = (if (abs(wide - tile.height) > abs(high - tile.height)) wide else high).roundToInt()))
        else resize(tile.copy(cols = nearestCols(wide, widthDp, GAP), height = (high / STEP).roundToInt() * STEP))
    }

    /** Makes a widget square, or lets its width and height differ again. False if a square doesn't fit. */
    fun square(id: Int, on: Boolean): Boolean {
        val tile = tiles.find { it.id == id } ?: return false
        if (tile.square == on) return true
        val side = maxOf(tileWidth(minOf(tile.cols, 3), widthDp, GAP).toInt(), minOf(tile.height, tileWidth(tile.cols, widthDp, GAP).toInt()))
        return resize(if (on) tile.copy(square = true, height = side) else tile.copy(square = false)).also { if (it) onResized(tiles) }
    }

    /** Applies the nearest size the widget supports and home has room for. */
    private fun resize(wanted: Tile): Boolean {
        val mates = unitOf(tiles, wanted.id).mapTo(HashSet()) { it.id }
        fun with(t: Tile) = tiles.map { if (it.id in mates) it.copy(cols = t.cols, height = t.height, square = t.square) else it }
        val fitted = fitTile(wanted, ::with, unitLimits(wanted), widthDp, roomDp, GAP) ?: return false
        if (fitted in tiles) return false
        submit(with(fitted), align)
        return true
    }

    /** What the corner handle does, for screen readers. */
    private fun describe(frame: View, id: Int) {
        fun action(label: Int, change: (Tile) -> Tile) = ViewCompat.addAccessibilityAction(frame, context.getString(label)) { _, _ ->
            val tile = tiles.find { it.id == id }
            (tile != null && resize(change(tile))).also { if (it) onResized(tiles) }
        }
        fun move(label: Int, step: Int) = ViewCompat.addAccessibilityAction(frame, context.getString(label)) { _, _ ->
            val next = moveUnit(tiles, id, step)
            (next != tiles).also { if (it) { submit(next, align); onResized(next) } }
        }
        move(R.string.move_back, -1)
        move(R.string.move_on, 1)
        ViewCompat.addAccessibilityAction(frame, context.getString(R.string.next_in_stack)) { _, _ -> flip(id, 1) }
        action(R.string.wider) { if (it.square) it.copy(height = it.height + 24) else it.copy(cols = it.cols + 1) }
        action(R.string.narrower) { if (it.square) it.copy(height = it.height - 24) else it.copy(cols = it.cols - 1) }
        action(R.string.taller) { it.copy(height = it.height + 24) }
        action(R.string.shorter) { it.copy(height = it.height - 24) }
        ViewCompat.addAccessibilityAction(frame, context.getString(R.string.edit)) { _, _ -> onHold(id); true }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        units(tiles).forEach { u -> if (u.size > 1 && u[0].id in placed) dots(canvas, u) }
        if (!editing) return
        tiles.forEach { t ->
            val f = frames.getValue(t.id)
            if (f.visibility != View.VISIBLE) return@forEach
            line.style = Paint.Style.STROKE
            line.alpha = if (t.id == selected) 255 else 80
            val r = RADIUS * density
            canvas.drawRoundRect(f.x, f.y, f.x + f.width, f.y + f.height, r, r, line)
            if (t.id == selected) {
                line.style = Paint.Style.FILL
                canvas.drawCircle(f.x + f.width - 4 * density, f.y + f.height - 4 * density, 9 * density, line)
            }
        }
    }

    /** One dot per tile, just under the stack. */
    private fun dots(canvas: Canvas, unit: List<Tile>) {
        val f = frames.getValue(unit[0].id)
        line.style = Paint.Style.FILL
        val step = 8 * density
        val first = f.left + f.width / 2f - step * (unit.size - 1) / 2
        unit.forEachIndexed { i, t ->
            line.alpha = if (isFront(t)) 230 else 90
            canvas.drawCircle(first + i * step, f.bottom + GAP * density / 2, 2 * density, line)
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
            // znbed's own widgets are in your color already.
            if ((t.mono || t.flip) && t.id > 0) setLayerType(LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = calm(this@ShelfView.style.ink, t.flip) }) else setLayerType(LAYER_TYPE_NONE, null)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            watch(e)
            return held || sideways(e)
        }

        private var flipped = false

        /** A clear sideways swipe on a stack. Taps and vertical swipes still reach the widget. */
        private fun sideways(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) flipped = false
            val id = tiles.find { frames[it.id] === this }?.takeIf { it.stack != 0 }?.id ?: return false
            val dx = e.x - x
            if (flipped || e.actionMasked != MotionEvent.ACTION_MOVE || abs(dx) < 3 * slop || abs(dx) < 2 * abs(e.y - y)) return flipped
            flipped = true
            removeCallbacks(hold)
            parent.requestDisallowInterceptTouchEvent(true)
            flip(id, if (dx < 0) 1 else -1)
            return true
        }

        @SuppressLint("ClickableViewAccessibility") // holding is also an accessibility action
        override fun onTouchEvent(e: MotionEvent): Boolean {
            watch(e)
            sideways(e)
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

        /** One color, like the calm icons: [ink] for the light parts, never brighter than they are. Swapped, light parts turn dark. */
        internal fun calm(ink: Int, flip: Boolean): ColorMatrixColorFilter {
            fun row(part: Int): FloatArray {
                val k = part / 255f * if (flip) -0.75f else 0.85f
                return floatArrayOf(0.213f * k, 0.715f * k, 0.072f * k, 0f, if (flip) 0.85f * part else 0f)
            }
            return ColorMatrixColorFilter(ColorMatrix(row(Color.red(ink)) + row(Color.green(ink)) + row(Color.blue(ink)) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
        }
    }
}
