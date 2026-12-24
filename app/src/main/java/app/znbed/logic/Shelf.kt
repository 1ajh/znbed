package app.znbed.logic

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
)

/** The sizes a widget says it supports. */
data class Limits(val minCols: Int = 1, val maxCols: Int = SHELF_COLUMNS, val minHeight: Int = 40, val maxHeight: Int = 1000) {
    fun clamp(tile: Tile) = tile.copy(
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
    val merged = both.map { it.copy(stack = number, cols = both.maxOf { t -> t.cols }, height = both.maxOf { t -> t.height }) }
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

private fun rows(tiles: List<Tile>): List<List<Tile>> {
    val rows = ArrayList<MutableList<Tile>>()
    for (t in units(tiles).map { it[0] }) {
        val last = rows.lastOrNull()
        if (last != null && last.sumOf { it.cols } + t.cols <= SHELF_COLUMNS) last += t else rows += mutableListOf(t)
    }
    return rows
}

/** The height these tiles want. */
fun wantedHeight(tiles: List<Tile>, gap: Float): Float =
    rows(tiles).let { r -> r.sumOf { row -> row.maxOf { it.height } } + gap * (r.size - 1).coerceAtLeast(0) }

/**
 * The place of each unit, by the id of its first tile. Tiles flow left to right and wrap, so they can never overlap. If [room] is short, rows give up
 * height down to what their widgets allow, then the last rows are left out. Nothing is scaled.
 */
fun placeTiles(tiles: List<Tile>, width: Float, room: Float, gap: Float, align: Align, minHeight: (Tile) -> Int): Map<Int, Box> {
    var rows = rows(tiles)
    fun least(row: List<Tile>) = row.maxOf { minOf(minHeight(it), it.height) }.toFloat()
    while (rows.isNotEmpty() && rows.sumOf { least(it).toDouble() } + gap * (rows.size - 1) > room) rows = rows.dropLast(1)
    if (rows.isEmpty()) return emptyMap()
    val wanted = rows.map { row -> row.maxOf { it.height }.toFloat() }
    val spare = wanted.zip(rows) { w, row -> w - least(row) }
    val over = (wanted.sum() + gap * (rows.size - 1) - room).coerceAtLeast(0f)
    val give = if (spare.sum() > 0) (over / spare.sum()).coerceAtMost(1f) else 0f
    val boxes = LinkedHashMap<Int, Box>()
    var y = 0f
    rows.forEachIndexed { i, row ->
        val height = wanted[i] - spare[i] * give
        val used = tileWidth(row.sumOf { it.cols }, width, gap)
        var x = when (align) {
            Align.LEFT -> 0f
            Align.CENTER -> (width - used) / 2
            Align.RIGHT -> width - used
        }
        for (t in row) {
            val w = tileWidth(t.cols, width, gap)
            boxes[t.id] = Box(x, y, w, minOf(t.height.toFloat(), height))
            x += w + gap
        }
        y += height + gap
    }
    return boxes
}

/** [tile] as tall as fits beside the others, or null if even its smallest size doesn't fit. */
fun fitTile(tile: Tile, others: (Tile) -> List<Tile>, limits: Limits, room: Float, gap: Float): Tile? {
    var t = limits.clamp(tile)
    while (wantedHeight(others(t), gap) > room) {
        if (t.height <= limits.minHeight) return null
        t = t.copy(height = (t.height - 4).coerceAtLeast(limits.minHeight))
    }
    return t
}
