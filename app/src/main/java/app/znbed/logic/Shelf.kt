package app.znbed.logic

const val SHELF_COLUMNS = 6

enum class Align { LEFT, CENTER, RIGHT }

/** znbed's own weather widget. Android numbers other apps' widgets from 1. */
const val WEATHER_ID = -1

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

private fun rows(tiles: List<Tile>): List<List<Tile>> {
    val rows = ArrayList<MutableList<Tile>>()
    for (t in tiles) {
        val last = rows.lastOrNull()
        if (last != null && last.sumOf { it.cols } + t.cols <= SHELF_COLUMNS) last += t else rows += mutableListOf(t)
    }
    return rows
}

/** The height these tiles want. */
fun wantedHeight(tiles: List<Tile>, gap: Float): Float =
    rows(tiles).let { r -> r.sumOf { row -> row.maxOf { it.height } } + gap * (r.size - 1).coerceAtLeast(0) }

/**
 * Tiles flow left to right and wrap, so they can never overlap. If [room] is short, rows give up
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
