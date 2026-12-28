package app.znbed.logic

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

const val SHELF_COLUMNS = 6

enum class Align { LEFT, CENTER, RIGHT }

/** znbed's own widgets. Android numbers other apps' widgets from 1. */
const val WEATHER_ID = -1
const val AGENDA_ID = -2
const val NOTE_ID = -3

/** One widget on home. Width in columns, height in dp. The rest is how its frame looks. */
data class Tile(
    val id: Int,
    val provider: String,
    val cols: Int,
    val height: Int,
    val mono: Boolean = false,
    val card: Boolean = false,
    val round: Boolean = true,
    val pad: Boolean = false,
    /** Tiles with the same number share one place, and you swipe between them. 0 is a place of its own. */
    val stack: Int = 0,
    /** As wide as it is high, wherever that falls between the columns. */
    val square: Boolean = false,
    /** Light and dark swapped, for bright widgets. */
    val flip: Boolean = false,
)

/** The sizes a widget says it supports. */
data class Limits(val minCols: Int = 1, val maxCols: Int = SHELF_COLUMNS, val minHeight: Int = 40, val maxHeight: Int = 1000,
    /** How small and large a square may be. Worked out from the rest if not given. */
    val minSide: Int? = null, val maxSide: Int? = null,
) {
    fun sides(width: Float, gap: Float): IntRange {
        val least = (minSide ?: maxOf(ceil(tileWidth(minCols, width, gap)).toInt(), minHeight)).coerceAtMost(width.toInt())
        return least..(maxSide ?: Int.MAX_VALUE).coerceIn(least, maxOf(least, width.toInt()))
    }

    fun clamp(tile: Tile, width: Float, gap: Float) = if (tile.square) sides(width, gap).let {
        tile.copy(height = tile.height.coerceIn(it), cols = nearestCols(tile.height.coerceIn(it).toFloat(), width, gap))
    } else tile.copy(
        cols = tile.cols.coerceIn(minCols, maxCols.coerceAtLeast(minCols)),
        height = tile.height.coerceIn(minHeight, maxHeight.coerceAtLeast(minHeight)),
    )
}

data class Box(val x: Float, val y: Float, val w: Float, val h: Float)

/** Width of [cols] columns in a shelf [width] wide. */
fun tileWidth(cols: Int, width: Float, gap: Float) = (width - gap * (SHELF_COLUMNS - 1)) / SHELF_COLUMNS * cols + gap * (cols - 1)

/** The fewest columns that are at least [wanted] wide. */
fun colsFor(wanted: Float, width: Float, gap: Float) =
    (1..SHELF_COLUMNS).firstOrNull { tileWidth(it, width, gap) >= wanted - 0.5f } ?: SHELF_COLUMNS

/** The number of columns closest to [wide]. */
fun nearestCols(wide: Float, width: Float, gap: Float) = (1..SHELF_COLUMNS).minBy { abs(tileWidth(it, width, gap) - wide) }

private fun Tile.high(width: Float) = if (square) minOf(height.toFloat(), width) else height.toFloat()
private fun Tile.wide(width: Float, gap: Float) = if (square) high(width) else tileWidth(cols, width, gap)

/** Tiles by place: a stack is one unit, any other tile is its own. */
fun units(tiles: List<Tile>): List<List<Tile>> = tiles.groupBy { if (it.stack != 0) "stack ${it.stack}" else "tile ${it.id}" }.values.toList()

fun unitOf(tiles: List<Tile>, id: Int): List<Tile> = units(tiles).find { u -> u.any { it.id == id } }.orEmpty()

/** Puts [id] and everything stacked with it on [onto]'s stack. The place grows to the larger of the two. */
fun stackOnto(tiles: List<Tile>, id: Int, onto: Int): List<Tile> {
    val moving = unitOf(tiles, id)
    val target = unitOf(tiles, onto)
    if (moving.isEmpty() || target.isEmpty() || moving == target) return tiles
    val number = target[0].stack.takeIf { it != 0 } ?: ((tiles.maxOf { it.stack }) + 1)
    val both = target + moving
    val merged = both.map { it.copy(stack = number, cols = both.maxOf { t -> t.cols }, height = both.maxOf { t -> t.height }, square = both.all { t -> t.square }) }
    return units(tiles).filter { it != moving }.flatMap { if (it == target) merged else it }
}

/** Gives [id] its own place again, right after the stack it was in. */
fun unstack(tiles: List<Tile>, id: Int): List<Tile> = units(tiles).flatMap { unit ->
    val out = unit.find { it.id == id }
    if (out == null || unit.size < 2) return@flatMap unit
    val left = unit - out
    (if (left.size == 1) listOf(left[0].copy(stack = 0)) else left) + out.copy(stack = 0)
}

/** Moves [id]'s place so that it comes [step] places later. */
fun moveUnit(tiles: List<Tile>, id: Int, step: Int): List<Tile> {
    val units = units(tiles).toMutableList()
    val from = units.indexOfFirst { u -> u.any { it.id == id } }
    val to = from + step
    if (from < 0 || to !in units.indices) return tiles
    units.add(to, units.removeAt(from))
    return units.flatten()
}

/** A removed tile must not leave a stack of one behind. */
fun without(tiles: List<Tile>, id: Int): List<Tile> = unstack(tiles, id).filter { it.id != id }

private fun rows(tiles: List<Tile>, width: Float, gap: Float): List<List<Tile>> {
    val rows = ArrayList<MutableList<Tile>>()
    for (t in units(tiles).map { it[0] }) {
        val last = rows.lastOrNull()
        if (last != null && last.fold(t.wide(width, gap)) { sum, it -> sum + gap + it.wide(width, gap) } <= width + 0.5f) last += t else rows += mutableListOf(t)
    }
    return rows
}

/** The height these tiles want. */
fun wantedHeight(tiles: List<Tile>, width: Float, gap: Float): Float =
    rows(tiles, width, gap).let { r -> r.fold(0f) { sum, row -> sum + row.maxOf { it.high(width) } } + gap * (r.size - 1).coerceAtLeast(0) }

/**
 * The place of each unit, by the id of its first tile. Tiles flow left to right and wrap, so they can never overlap. If [room] is short, rows give up
 * height down to what their widgets allow, then the last rows are left out. Nothing is scaled.
 */
fun placeTiles(tiles: List<Tile>, width: Float, room: Float, gap: Float, align: Align, minHeight: (Tile) -> Int): Map<Int, Box> {
    var rows = rows(tiles, width, gap)
    fun least(row: List<Tile>) = row.maxOf { minOf(minHeight(it).toFloat(), it.high(width)) }
    while (rows.isNotEmpty() && rows.sumOf { least(it).toDouble() } + gap * (rows.size - 1) > room) rows = rows.dropLast(1)
    if (rows.isEmpty()) return emptyMap()
    val wanted = rows.map { row -> row.maxOf { it.high(width) } }
    val spare = wanted.zip(rows) { w, row -> w - least(row) }
    val over = (wanted.sum() + gap * (rows.size - 1) - room).coerceAtLeast(0f)
    val give = if (spare.sum() > 0) (over / spare.sum()).coerceAtMost(1f) else 0f
    val boxes = LinkedHashMap<Int, Box>()
    var y = 0f
    rows.forEachIndexed { i, row ->
        val height = wanted[i] - spare[i] * give
        fun high(t: Tile) = minOf(t.high(width), height)
        fun wide(t: Tile) = if (t.square) high(t) else t.wide(width, gap)
        val used = row.fold(-gap) { sum, t -> sum + gap + wide(t) }
        var x = when (align) {
            Align.LEFT -> 0f
            Align.CENTER -> (width - used) / 2
            Align.RIGHT -> width - used
        }
        for (t in row) {
            val w = wide(t)
            boxes[t.id] = Box(x, y, w, high(t))
            x += w + gap
        }
        y += height + gap
    }
    return boxes
}

/** [tile] as tall as fits beside the others, or null if even its smallest size doesn't fit. */
fun fitTile(tile: Tile, others: (Tile) -> List<Tile>, limits: Limits, width: Float, room: Float, gap: Float): Tile? {
    if (tile.square && (limits.minSide ?: 0) > width) return null
    var t = limits.clamp(tile, width, gap)
    val least = if (t.square) limits.sides(width, gap).first else limits.minHeight
    while (wantedHeight(others(t), width, gap) > room) {
        if (t.height <= least) return null
        t = t.copy(height = t.height - 1)
    }
    return t
}

/** [wanted] and everything stacked with it at the nearest size that is supported and fits, or null if none does. */
fun resized(tiles: List<Tile>, wanted: Tile, limits: Limits, width: Float, room: Float, gap: Float): List<Tile>? {
    val mates = unitOf(tiles, wanted.id).mapTo(HashSet()) { it.id }
    fun with(t: Tile) = tiles.map { if (it.id in mates) it.copy(cols = t.cols, height = t.height, square = t.square) else it }
    return fitTile(wanted, ::with, limits, width, room, gap)?.let(::with)
}

/** How much a square grows. It follows the direction the finger went further in, and never jumps when that changes. */
fun squareStep(dx: Float, dy: Float) = if (dx * dy < 0) dx + dy else if (abs(dx) > abs(dy)) dx else dy

/** How far past the edge, in dp, before a square sends its neighbors to another row. */
private const val HOLD = 16

/**
 * The tiles after the corner of [id] was dragged by [dx] and [dy] from where it was [wide] by [high]. Counting from there, and not from where the tile is
 * now, keeps its size steady when it lands in another row. Changes that move things need a clear pull, so nothing flickers at the edge.
 */
fun dragCorner(tiles: List<Tile>, id: Int, wide: Float, high: Float, dx: Float, dy: Float, limits: Limits, width: Float, room: Float, gap: Float): List<Tile>? {
    val now = tiles.find { it.id == id } ?: return null
    if (!now.square) {
        val cols = if (abs(wide + dx - tileWidth(now.cols, width, gap)) < 0.65f * (tileWidth(1, width, gap) + gap)) now.cols else nearestCols(wide + dx, width, gap)
        return resized(tiles, now.copy(cols = cols, height = ((high + dy) / HEIGHT_STEP).roundToInt() * HEIGHT_STEP), limits, width, room, gap)
    }
    val next = resized(tiles, now.copy(height = (high + squareStep(dx, dy)).roundToInt()), limits, width, room, gap) ?: return null
    fun shape(all: List<Tile>) = rows(all, width, gap).map { row -> row.map { it.id } }
    val shape = shape(tiles)
    if (shape(next) == shape) return next
    // The size closest to the finger that leaves the neighbors where they are.
    val to = next.first { it.id == id }.height
    val held = (if (to > now.height) to downTo now.height else to..now.height).firstNotNullOfOrNull { side ->
        resized(tiles, now.copy(height = side), limits, width, room, gap)?.takeIf { shape(it) == shape }
    } ?: return next
    return if (abs(to - held.first { it.id == id }.height) < HOLD) held else next
}

private const val HEIGHT_STEP = 8
