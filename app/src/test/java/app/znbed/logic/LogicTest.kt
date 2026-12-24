package app.znbed.logic

import org.junit.Assert.assertEquals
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
}
