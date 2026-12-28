package app.znbed.ui

import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import app.znbed.data.Config
import app.znbed.data.ConfigStore
import app.znbed.data.Icons
import app.znbed.data.Look
import app.znbed.data.WeatherAt
import app.znbed.data.WeatherPrefs
import app.znbed.data.WeatherSource
import app.znbed.logic.WEATHER_ID
import app.znbed.logic.Weather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import java.io.IOException

/** Uses a real Open-Meteo answer for Berlin: 8 °C or so and rain, saved at [asked]. */
class WeatherTest : HomeTest() {
    private fun file(name: String) = javaClass.getResource("/$name")!!.readText()
    private val answer = file("forecast.json")
    private val asked = org.json.JSONObject(answer).getJSONObject("current").getLong("time") * 1000
    private val temp = org.json.JSONObject(answer).getJSONObject("current").getDouble("temperature_2m")
    private val berlin = WeatherPrefs(WeatherAt.CITY, "Berlin", 52.52437, 13.41053, fahrenheit = false)
    private var time = asked
    private val urls = ArrayList<String>()
    private var online = true

    private fun source() = WeatherSource(home).also { it.clock = { time }; it.download = ::answer }
    private fun answer(url: String): String {
        synchronized(urls) { urls += url }
        if (!online) throw IOException("offline")
        return answer
    }

    private fun WeatherSource.ask(prefs: WeatherPrefs = berlin): Weather? {
        refresh(prefs) {}
        Thread.sleep(200)
        idle(10)
        return current(prefs)
    }

    @Test fun readsARealAnswer() {
        val w = Weather.parse(answer, asked)
        assertEquals(temp, w.temp, 0.0)
        assertEquals(144, w.hours.size)
        assertEquals(6, w.days.size)
        assertEquals("46°", Weather.degrees(7.8, true))
        assertEquals("0°", Weather.degrees(-0.4, false))
        assertTrue(w.hoursFrom(asked).first().at - asked <= Weather.HOUR)
        assertEquals(6, w.daysFrom(asked).size)
    }

    @Test fun asksOnlyWhenOldAndOnlyForARoughPlace() {
        val s = source()
        assertNotNull(s.ask())
        assertTrue(urls.single().contains("latitude=52.5&longitude=13.4&"))
        time += 59 * 60_000
        s.ask()
        assertEquals("fresh for an hour", 1, urls.size)
        time += 2 * 60_000
        s.ask()
        assertEquals(2, urls.size)
    }

    @Test fun offlineShowsTheForecastForNowWithItsAgeThenRecovers() {
        val s = source()
        s.ask()
        online = false
        time += 5 * Weather.HOUR
        val old = s.ask()!!
        val hour = old.hours.last { it.at <= time }
        assertEquals("the forecast for this hour, not the old reading", hour.temp, old.tempAt(time), 0.0)
        assertTrue(weatherLine(home, old, time, false).endsWith("· 5 h ago"))
        // It retries, but not in a tight loop.
        s.ask()
        assertEquals(2, urls.size)
        online = true
        time += 61_000
        assertTrue(!s.ask()!!.isOld(time))
        // After a restart the saved answer is there without asking.
        assertNotNull(source().current(berlin))
    }

    @Test fun neverShowsWeatherThatNoLongerSaysAnythingOrIsForElsewhere() {
        val s = source()
        s.ask()
        assertNull(s.current(berlin.copy(lat = 1.0)))
        time += 8 * 24 * Weather.HOUR
        assertNull(s.current(berlin))
    }

    @Test fun nonsenseAnswersAreIgnored() {
        val s = source()
        listOf("", "<html>", "{}", "{\"current\":{}}").forEach { bad ->
            s.download = { bad }
            time += 120_000
            assertNull(s.ask())
        }
        assertEquals(temp, s.also { it.download = ::answer; time += 120_000 }.ask()!!.temp, 0.0)
    }

    @Test fun aPhoneThatBlocksInternetIsJustOffline() {
        val s = source()
        s.download = { throw SecurityException("no INTERNET permission") }
        assertNull(s.ask())
        s.download = ::answer
        time += 120_000
        assertEquals("and it asks again later", temp, s.ask()!!.temp, 0.0)
    }

    @Test fun aReturningConnectionIsTriedAtOnce() {
        val s = source()
        s.connected(1)
        online = false
        assertNull(s.ask())
        online = true
        time += 4_000
        s.connected(1)
        assertNull("same connection: wait a minute", s.ask())
        s.connected(2)
        assertEquals(temp, s.ask()!!.temp, 0.0)
        assertEquals(2, urls.size)
    }

    @Test fun aConnectionThatReturnsDuringAFailingTryIsUsed() {
        val s = source()
        val gate = java.util.concurrent.CountDownLatch(1)
        var first = true
        s.download = { url -> if (first) { first = false; gate.await(); throw IOException("offline") } else answer(url) }
        s.refresh(berlin) {}
        s.connected(2)
        gate.countDown()
        repeat(3) { Thread.sleep(150); idle(10) }
        assertEquals(temp, s.current(berlin)!!.temp, 0.0)
        assertEquals(1, urls.size)
    }

    @Test fun aForecastFromAnOlderVersionIsCompletedOnce() {
        java.io.File(home.filesDir, "weather.json").writeText(org.json.JSONObject().put("at", asked).put("place", berlin.key).put("answer", answer).toString())
        val s = source()
        assertNotNull("shown until then", s.current(berlin))
        s.ask()
        time += 120_000
        s.ask()
        source().ask()
        assertEquals(1, urls.size)
    }

    @Test fun offMeansNothingIsSent() {
        source().ask(WeatherPrefs())
        assertEquals(emptyList<String>(), urls)
        assertEquals(View.GONE, home.weatherLine.visibility)
    }

    /** An answer with everything the full forecast shows, made from the plain one. */
    private fun fullAnswer() = org.json.JSONObject(answer).apply {
        getJSONObject("current").put("apparent_temperature", 5.2).put("relative_humidity_2m", 81).put("wind_speed_10m", 17.6)
        getJSONObject("hourly").run { put("precipitation_probability", org.json.JSONArray(List(getJSONArray("time").length()) { (it * 7) % 100 })) }
        getJSONObject("daily").run {
            val t = getJSONArray("time")
            fun row(name: String, value: (Int) -> Any) = put(name, org.json.JSONArray(List(t.length(), value)))
            row("precipitation_probability_max") { it * 15 }
            row("sunrise") { t.getLong(it) + 8 * 3600 + 900 }
            row("sunset") { t.getLong(it) + 15 * 3600 + 3300 }
            row("uv_index_max") { if (it == 2) org.json.JSONObject.NULL else 0.6 }
        }
    }.toString()

    @Test fun fullForecast() {
        val plain = Weather.parse(answer, asked)
        assertNull("older saved answers still work", plain.extra.feels)
        assertNull(plain.days[0].sunrise)
        val w = Weather.parse(fullAnswer(), asked)
        assertEquals(81, w.extra.humidity)
        assertNull(w.days[2].uv)
        app().weather.clock = { time }
        app().weather.download = { fullAnswer() }
        app().save(app().config.copy(weather = berlin))
        use(Look())
        app().weather.refresh(berlin) {}
        Thread.sleep(300); idle(50)
        use(Look(font = "figtree"))
        home.weatherLine.performClick()
        assertEquals(WeatherActivity::class.java.name, org.robolectric.Shadows.shadowOf(home).nextStartedActivity.component!!.className)
        val page = org.robolectric.Robolectric.buildActivity(WeatherActivity::class.java).setup().get()
        fun texts(v: View): List<String> = if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull((v as? android.widget.TextView)?.text?.toString())
        val all = texts(page.window.decorView)
        for (t in listOf("Feels like", "18 km/h", "81%", "Sunrise", "Berlin")) assertTrue("$t in $all", all.any { t in it })
        shot("forecast", page.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0))
        time += 30 * 3600_000L
        app().weather.download = { throw IOException("offline") }
        val later = org.robolectric.Robolectric.buildActivity(WeatherActivity::class.java).setup().get()
        assertTrue("old readings aren't shown as now", texts(later.window.decorView).none { "Feels like" in it || "81%" == it })
    }

    @Test fun findsCities() {
        val s = source()
        s.download = { file("places.json") }
        var found: List<app.znbed.data.City>? = null
        s.search("Berlin") { found = it }
        Thread.sleep(200); idle(10)
        assertEquals("Berlin", found!![0].name)
        assertEquals("State of Berlin, Germany", found!![0].area)
        s.download = { "{\"generationtime_ms\":0.4}" }
        s.search("Qqqq") { found = it }
        Thread.sleep(200); idle(10)
        assertEquals(emptyList<app.znbed.data.City>(), found)
    }

    @Test fun settingsAreKept() {
        val c = Config(weather = berlin.copy(fahrenheit = true))
        app().io.submit { ConfigStore(home.filesDir).save(c) }.get() // after whatever home itself is still saving
        assertEquals(c, ConfigStore(home.filesDir).load())
    }

    /** The real home screen and widget, at several sizes. */
    @Test fun screens() {
        fakeIcons(30, Icons.CALM)
        app().weather.clock = { time }
        app().weather.download = ::answer
        app().save(app().config.copy(pins = listOf("Firefox", "Discord", "TikTok", "YouTube", "Apple Music", "SoundCloud").map(::key), weather = berlin))
        use(Look())
        app().weather.refresh(berlin) {}
        Thread.sleep(300)
        idle(10)
        use(Look(font = "itim"))
        assertTrue(home.weatherLine.text.startsWith(Weather.degrees(temp, false)))
        home.addOwn(Own.WEATHER)
        idle(200)
        assertEquals(WEATHER_ID, app().config.tiles.single().id)
        assertEquals("not said twice", View.GONE, home.weatherLine.visibility)
        shot("weather-edit")
        controller.newIntent(android.content.Intent())
        shot("weather")
        val w = app().weather.current(berlin)
        val sheet = object : View(home) {
            override fun onDraw(c: Canvas) {
                var x = 20f
                listOf(92 to 48, 142 to 100, 292 to 56, 292 to 112, 292 to 220).forEach { (wide, tall) ->
                    val v = WeatherView(home, Style(home, Look()))
                    v.show(w, time, false, "")
                    v.layout(0, 0, wide * 3, tall * 3)
                    c.save(); c.translate(x, 20f)
                    c.drawRect(-4f, -4f, wide * 3 + 4f, tall * 3 + 4f, android.graphics.Paint().apply { color = 0xFF222222.toInt() })
                    c.clipRect(0, 0, wide * 3, tall * 3)
                    v.draw(c); c.restore()
                    x += wide * 3 + 30
                }
            }
        }.apply { layout(0, 0, 3520, 700) }
        shot("weather-sizes", sheet)
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.show(SettingsActivity.Page.WEATHER)
        shot("settings-weather", settings.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
    }
}
