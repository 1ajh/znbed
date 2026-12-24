package app.znbed.data

import app.znbed.logic.Align
import app.znbed.logic.Tile
import app.znbed.logic.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ConfigTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun roundTrip() {
        val c = Config(listOf("b", "a"), setOf("h"), mapOf("a" to "Ápp \"x\""), mapOf("a" to Usage(1.5, 99)), listOf("z"), 7,
            Look("itim", TextSize.HUGE, bold = true, contrast = true, spacing = Spacing.ROOMY, icons = Icons.PACK + "a.b",
                railLeft = true, railHeight = RailHeight.HIGH, haptics = false, battery = false),
            listOf(Tile(4, "a/.B", 3, 144, mono = true, card = true, round = false, pad = true, square = true, flip = true), Tile(9, "c/.D", 6, 80)), Align.RIGHT,
            WeatherPrefs(WeatherAt.CITY, "Ulm", 48.4, 10.0, fahrenheit = true))
        val store = ConfigStore(tmp.root)
        store.save(c)
        assertEquals(c, store.load())
    }

    @Test fun missingFileAndUnknownFields() {
        assertEquals(Config(), ConfigStore(tmp.root).load())
        assertEquals(Config(pins = listOf("a")), Config.fromJson("""{"pins":["a"],"fromTheFuture":{"x":1}}"""))
    }

    @Test fun unknownLookValuesFallBack() {
        assertEquals(Look(font = "itim"), Config.fromJson("""{"look":{"font":"itim","text":"giant","spacing":3}}""").look)
    }

    @Test fun damagedFileIsKept() {
        File(tmp.root, "config.json").writeText("{\"pins\": [\"a\"")
        assertEquals(Config(), ConfigStore(tmp.root).load())
        assertEquals("{\"pins\": [\"a\"", File(tmp.root, "config.bad.json").readText())
        assertFalse(File(tmp.root, "config.json").exists())
    }
}
