package app.znbed.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.znbed.logic.Weather
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

enum class WeatherAt { OFF, HERE, CITY }

data class WeatherPrefs(
    val at: WeatherAt = WeatherAt.OFF, val city: String = "", val lat: Double = 0.0, val lon: Double = 0.0,
    val fahrenheit: Boolean = Locale.getDefault().country == "US",
) {
    /** Changes whenever saved weather would be for the wrong place. */
    val key get() = if (at == WeatherAt.CITY) "$lat,$lon" else at.name

    fun toJson(): JSONObject = JSONObject().put("at", at.name.lowercase()).put("city", city).put("lat", lat).put("lon", lon)
        .put("units", if (fahrenheit) "f" else "c")

    companion object {
        fun fromJson(o: JSONObject?): WeatherPrefs = if (o == null) WeatherPrefs() else WeatherPrefs(
            WeatherAt.entries.find { it.name.equals(o.optString("at"), true) } ?: WeatherAt.OFF,
            o.optString("city"), o.optDouble("lat", 0.0), o.optDouble("lon", 0.0),
            when (o.optString("units")) { "f" -> true; "c" -> false; else -> WeatherPrefs().fahrenheit },
        )
    }
}

data class City(val name: String, val area: String, val lat: Double, val lon: Double)

/** Weather from Open-Meteo. Asked for only while home is on screen; the last answer is kept for next time. */
class WeatherSource(private val context: Context) {
    private val file = File(context.filesDir, "weather.json")
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var saved: Weather? = null
    private var savedFor: String? = null

    /** Saved by an older version that asked for less, so worth asking again. */
    private var partial = false
    private var busy = false
    private var triedAt = 0L
    private var triedFor: String? = null
    private var network = 0L
    private var again = false

    /** Replaced in tests. */
    internal var download: (String) -> String = ::get
    internal var clock: () -> Long = System::currentTimeMillis

    init {
        try {
            if (file.exists()) JSONObject(file.readText()).let {
                saved = Weather.parse(it.getString("answer"), it.getLong("at"))
                savedFor = it.getString("place")
                partial = it.optInt("version") < VERSION
            }
        } catch (e: JSONException) {
            Log.w("znbed", "Saved weather is damaged", e)
        } catch (e: IOException) {
            Log.w("znbed", "Can't read saved weather", e)
        }
    }

    fun now() = clock()

    /** The newest weather for this place, if it still says anything about now. */
    fun current(prefs: WeatherPrefs) = saved?.takeIf { savedFor == prefs.key && it.covers(clock()) }

    fun mayLocate() = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** A new connection is worth a try straight away, even if the last one just failed or is still failing. */
    fun connected(handle: Long) {
        if (handle == network) return
        network = handle
        triedFor = null
        again = busy
    }

    /** Asks again if the weather is over an hour old, at most once a minute on the same connection. */
    fun refresh(prefs: WeatherPrefs, done: () -> Unit) {
        val now = clock()
        if (prefs.at == WeatherAt.OFF || busy) return
        if (current(prefs)?.isOld(now) == false && !partial) return
        if (triedFor == prefs.key && now - triedAt in 0..60_000) return
        busy = true
        triedAt = now
        triedFor = prefs.key
        if (prefs.at == WeatherAt.CITY) fetch(prefs, prefs.lat, prefs.lon, done)
        else locate { lat, lon -> if (lat == null || lon == null) finish(prefs, done) else fetch(prefs, lat, lon, done) }
    }

    private fun finish(prefs: WeatherPrefs, done: () -> Unit) {
        busy = false
        done()
        if (!again) return
        again = false
        triedFor = null
        refresh(prefs, done)
    }

    @SuppressLint("MissingPermission") // checked first
    private fun locate(found: (Double?, Double?) -> Unit) {
        if (!mayLocate()) return found(null, null)
        val manager = context.getSystemService(LocationManager::class.java)
        val known = manager.allProviders
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { it in known && manager.isProviderEnabled(it) }
        fun last() = known.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
        // A recent position is plenty for weather and costs no battery.
        val recent = last()?.takeIf { clock() - it.time < Weather.HOUR }
        if (recent != null || provider == null) return (recent ?: last()).let { found(it?.latitude, it?.longitude) }
        manager.getCurrentLocation(provider, null, context.mainExecutor) { l -> (l ?: last()).let { found(it?.latitude, it?.longitude) } }
    }

    private fun fetch(prefs: WeatherPrefs, lat: Double, lon: Double, done: () -> Unit) = worker.execute {
        // One decimal is about 10 km: enough for weather, not enough to say where you live.
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${rough(lat)}&longitude=${rough(lon)}" +
            "&current=temperature_2m,weather_code,apparent_temperature,relative_humidity_2m,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max" +
            "&timezone=auto&timeformat=unixtime&forecast_days=8"
        val at = clock()
        val answer = attempt { download(url).let { it to Weather.parse(it, at) } }
        if (answer != null) attempt {
            writeAtomically(file, JSONObject().put("at", at).put("place", prefs.key).put("answer", answer.first).put("version", VERSION).toString())
        }
        main.post {
            if (answer != null) { saved = answer.second; savedFor = prefs.key; partial = false }
            finish(prefs, done)
        }
    }

    /** Null means it couldn't ask; empty means there is no such place. */
    fun search(name: String, done: (List<City>?) -> Unit) = worker.execute {
        val found = attempt {
            val url = "https://geocoding-api.open-meteo.com/v1/search?count=8&language=${Locale.getDefault().language}&name=" + URLEncoder.encode(name, "UTF-8")
            val list = JSONObject(download(url)).optJSONArray("results")
            List(list?.length() ?: 0) { i ->
                val o = list!!.getJSONObject(i)
                City(o.getString("name"), listOf(o.optString("admin1"), o.optString("country")).filter { it.isNotEmpty() }.joinToString(", "),
                    o.getDouble("latitude"), o.getDouble("longitude"))
            }
        }
        main.post { done(found) }
    }

    private fun rough(v: Double) = String.format(Locale.ROOT, "%.1f", (v * 10).roundToInt() / 10.0)

    private fun <T> attempt(action: () -> T): T? = try {
        action()
    } catch (e: IOException) {
        Log.w("znbed", "No weather: ${e.javaClass.simpleName}")
        null
    } catch (e: JSONException) {
        Log.w("znbed", "The weather answer made no sense", e)
        null
    } catch (e: RuntimeException) { // some phones let you take away an app's internet
        Log.w("znbed", "Can't ask for weather", e)
        null
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }

    private companion object { const val VERSION = 2 }
}
