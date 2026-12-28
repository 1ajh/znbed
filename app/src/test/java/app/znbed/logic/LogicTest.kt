package app.znbed.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private fun app(label: String) = AppEntry(label, label, "1")
    private fun labels(q: String, vararg names: String, score: (String) -> Double = { 0.0 }) =
        search(names.map(::app), q, score).map { it.label }

    @Test fun sectionsHandleOddNames() {
        assertEquals('E', sectionOf("Éclair"))
        assertEquals('Z', sectionOf(" zoom"))
        listOf("1Password", "🎵 Music", "", "   ").forEach { assertEquals(it, '#', sectionOf(it)) }
    }

    @Test fun sortPutsOtherFirstAndIgnoresCaseAndAccents() {
        assertEquals(listOf("1Password", "app", "Éclair", "Edge", "Zoom"),
            sortApps(listOf("Zoom", "Edge", "app", "Éclair", "1Password").map(::app)).map { it.label })
    }

    @Test fun railSticksUntilClearlyPastTheBorder() {
        val r = RailSelector()
        assertEquals(3, r.start(3.5f, 26))
        assertEquals(3, r.move(4.2f, false))
        assertEquals(4, r.move(4.31f, false))
        assertEquals(4, r.move(3.8f, false))
        assertEquals(3, r.move(3.69f, false))
    }

    @Test fun railLocksJumpsAndClamps() {
        val r = RailSelector()
        r.start(3.5f, 26)
        assertEquals(3, r.move(20f, true))
        assertEquals(20, r.move(20f, false))
        assertEquals(25, r.move(400f, false))
        assertEquals(0, r.move(-50f, false))
    }

    @Test fun searchOrder() {
        assertEquals(listOf("Maps", "Google Maps", "My Apple Player", "Bitmap"),
            labels("map", "Bitmap", "Google Maps", "Maps", "My Apple Player"))
        assertEquals(listOf("Éclair"), labels("ecl", "Éclair", "Edge"))
        assertEquals(emptyList<String>(), labels("zzz", "Maps"))
        assertEquals(listOf("Maps", "Edge"), labels("  ", "Maps", "Edge"))
    }

    @Test fun searchTiesGoToMostUsed() {
        assertEquals(listOf("Spotify", "Spark"),
            labels("sp", "Spark", "Spotify") { if (it == "Spotify") 5.0 else 1.0 })
    }

    @Test fun topAppsSkipMissingPinsAndKeepOrder() {
        assertEquals(listOf("c", "a", "x"), topApps(listOf("c", "gone", "a"), listOf("a", "x"), setOf("a", "c", "x")))
        val many = (1..12).map { "p$it" }
        assertEquals(many.take(8), topApps(many, listOf("x"), many.toSet() + "x"))
    }

    @Test fun autoPrefersRecentUseThenDefaults() {
        val day = 86_400_000L
        val usage = mapOf("old" to Usage(4.0, 0), "new" to Usage(3.0, 28 * day))
        assertEquals(listOf("new", "old", "phone"),
            pickAuto(listOf("pin"), usage, listOf("phone", "pin", "new"), setOf("pin", "old", "new", "phone"), 28 * day))
        assertEquals(1.5, Usage(1.0, 0).plusLaunch(14 * day).score, 1e-9)
    }

    @Test fun sectionsSitMidScreenUnlessTheyNeedTheRoom() {
        assertEquals(450, sectionTop(1000, 100))
        assertEquals(200, sectionTop(1000, 800))
        assertEquals(0, sectionTop(1000, 3000))
    }

    @Test fun railStaysOutOfTheCornerAndWithinOneSlide() {
        val full = railBox(740f, 26, 26f, 72f)
        assertEquals(740f - 72f, full.top + full.row * 26, 0.01f)
        assertEquals(740f * 0.56f, full.row * 26, 0.01f)
        assertEquals(26f, railBox(740f, 5, 26f, 72f).row, 0f)
        assertEquals(0f, railBox(100f, 26, 26f, 72f).top, 0f)
    }

    /** Any mix of tiles, in any room: never overlapping, never outside, never below a widget's minimum. */
    @Test fun tilesNeverOverlapOrOverflow() {
        val random = kotlin.random.Random(7)
        repeat(2000) {
            val tiles = List(random.nextInt(1, 7)) { i -> Tile(i, "p", random.nextInt(1, 7), random.nextInt(40, 300), square = random.nextInt(3) == 0) }
            val least = tiles.associate { it.id to random.nextInt(40, 200) }
            val room = random.nextInt(0, 500).toFloat()
            val boxes = placeTiles(tiles, 292f, room, 8f, Align.entries.random(random)) { least.getValue(it.id) }
            boxes.forEach { (id, b) ->
                assertTrue(b.x >= -0.01f && b.y >= 0 && b.x + b.w <= 292.01f && b.y + b.h <= room + 0.01f)
                assertTrue(b.h >= minOf(least.getValue(id), tiles[id].height) - 0.01f)
                if (tiles[id].square) assertEquals(b.h, b.w, 0.01f)
            }
            boxes.values.toList().let { l ->
                for (i in l.indices) for (j in 0 until i) {
                    val a = l[i]; val b = l[j]
                    assertTrue(a.x >= b.x + b.w - 0.01f || b.x >= a.x + a.w - 0.01f || a.y >= b.y + b.h - 0.01f || b.y >= a.y + a.h - 0.01f)
                }
            }
        }
    }

    @Test fun tilesSitLeftSideBySideAndKeepTheirSizeWhenThereIsRoom() {
        val boxes = placeTiles(listOf(Tile(1, "p", 3, 144), Tile(2, "p", 3, 80), Tile(3, "p", 2, 40)), 292f, 400f, 8f, Align.LEFT) { 40 }
        assertEquals(Box(0f, 0f, 142f, 144f), boxes[1])
        assertEquals(Box(150f, 0f, 142f, 80f), boxes[2])
        assertEquals(0f, boxes.getValue(3).x, 0f)
        assertEquals(152f, boxes.getValue(3).y, 0f)
    }

    @Test fun draggingAnAppOnHomePinsWhatIsAboveIt() {
        val rows = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "a"), movePin(rows, listOf("a", "b"), 1, 0))
        assertEquals("an app that is away keeps its pin", listOf("b", "a", "gone"), movePin(rows, listOf("a", "gone", "b"), 0, 1))
        assertEquals("a suggestion dragged up becomes a pin", listOf("d", "a"), movePin(rows, listOf("a"), 3, 0))
        assertEquals("a pin dragged down keeps what it passed", listOf("b", "c", "a"), movePin(rows, listOf("a"), 0, 2))
        for (from in rows.indices) for (to in rows.indices) for (n in 0..4) {
            val pins = movePin(rows, rows.take(n), from, to)
            assertEquals("home looks the way you left it", rows.toMutableList().apply { add(to, removeAt(from)) }, pins + rows.filter { it !in pins })
        }
    }

    @Test fun squaresAreAsWideAsHighAndSitSideBySide() {
        val two = listOf(Tile(1, "p", 3, 142, square = true), Tile(2, "p", 3, 142, square = true))
        val boxes = placeTiles(two, 292f, 400f, 8f, Align.LEFT) { 40 }
        assertEquals(Box(0f, 0f, 142f, 142f), boxes[1])
        assertEquals(Box(150f, 0f, 142f, 142f), boxes[2])
        assertEquals("they shrink together when there is little room", Box(0f, 0f, 100f, 100f), placeTiles(two, 292f, 100f, 8f, Align.LEFT) { 40 }[1])
        val limits = Limits(minSide = 60, maxSide = 200)
        assertEquals(60, limits.clamp(Tile(1, "p", 3, 10, square = true), 292f, 8f).height)
        assertEquals(200, limits.clamp(Tile(1, "p", 3, 900, square = true), 292f, 8f).height)
        assertEquals("never wider than home", 292, Limits().clamp(Tile(1, "p", 3, 900, square = true), 292f, 8f).height)
    }

    /** Drags the corner of tile [id] through [path] without letting go, the way home does. */
    private fun drag(tiles: List<Tile>, id: Int, room: Float, path: List<Pair<Float, Float>>): List<List<Tile>> {
        val start = tiles.first { it.id == id }
        val wide = if (start.square) start.height.toFloat() else tileWidth(start.cols, 294f, 8f)
        var now = tiles
        return path.map { (dx, dy) -> now = dragCorner(now, id, wide, start.height.toFloat(), dx, dy, Limits(minHeight = 40, minSide = 60), 294f, room, 8f) ?: now; now }
    }

    private fun below(tiles: List<Tile>) = placeTiles(tiles, 294f, 1000f, 8f, Align.LEFT) { 40 }.getValue(2).y > 0

    @Test fun aNeighborStaysPutWhenGrowingWouldGainNothing() {
        // The shelf in the user's video: 257 high, so under a 104 high neighbor a square can be 145 at most. Beside it, 143.
        val tiles = listOf(Tile(1, "p", 2, 100, square = true), Tile(2, "p", 3, 104))
        val seen = drag(tiles, 1, 257f, (0..120).map { it.toFloat() to it * 0.9f })
        assertTrue(seen.none(::below))
        assertEquals("it stops where the neighbor begins", 143, seen.last()[0].height)
        assertEquals("sizes only grow", seen.map { it[0].height }.sorted(), seen.map { it[0].height })
    }

    @Test fun aNeighborMovesOnceAndDoesNotFlicker() {
        val tiles = listOf(Tile(1, "p", 2, 100, square = true), Tile(2, "p", 3, 104))
        // Out slowly with a trembling finger, then back.
        val out = (0..200).map { it * 0.5f + if (it % 2 == 0) 3f else -3f }
        val seen = drag(tiles, 1, 600f, (out + out.reversed()).map { it to 0f }).map(::below)
        assertEquals("down once, up once", 2, seen.zipWithNext().count { (a, b) -> a != b })
        assertTrue(!seen.last())
    }

    @Test fun aWidgetThatDropsToTheNextRowKeepsItsHeight() {
        val tiles = listOf(Tile(1, "p", 2, 100, square = true), Tile(2, "p", 3, 104))
        val out = (0..150).map { it.toFloat() + if (it % 2 == 0) 2f else -2f }
        val seen = drag(tiles, 2, 257f, (out + out.reversed()).map { it to 0f })
        assertTrue("wider only fits below", below(seen[150]))
        assertTrue(seen.all { it[1].height == 104 })
        assertEquals("one step at a time", listOf(3, 4, 5, 6, 5, 4, 3), seen.map { it[1].cols }.fold(listOf<Int>()) { l, c -> if (l.lastOrNull() == c) l else l + c })
    }

    @Test fun aSquareFollowsEitherDirectionWithoutJumping() {
        assertEquals(30f, squareStep(30f, 0f), 0f)
        assertEquals(-40f, squareStep(-10f, -40f), 0f)
        assertEquals(30f, squareStep(30f, 20f), 0f)
        for (dx in -50..50) for (dy in -50..50) assertTrue(kotlin.math.abs(squareStep(dx + 1f, dy.toFloat()) - squareStep(dx.toFloat(), dy.toFloat())) <= 1f)
    }

    @Test fun aTileThatCannotFitIsRefused() {
        val old = Tile(1, "p", 6, 150)
        val limits = Limits(minHeight = 60)
        assertEquals(92, fitTile(Tile(2, "p", 6, 144), { listOf(old, it) }, limits, 292f, 250f, 8f)!!.height)
        assertEquals(null, fitTile(Tile(2, "p", 6, 144), { listOf(old, it) }, limits, 292f, 200f, 8f))
    }
}
