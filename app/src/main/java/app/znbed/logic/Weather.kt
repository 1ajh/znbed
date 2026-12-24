package app.znbed.logic

import org.json.JSONObject
import kotlin.math.roundToInt

/** [at] is the start of the hour or day in ms; temperatures are in °C. */
data class Hour(val at: Long, val temp: Double, val code: Int, val rain: Int? = null)
data class Day(
    val at: Long, val high: Double, val low: Double, val code: Int,
    val rain: Int? = null, val sunrise: Long? = null, val sunset: Long? = null, val uv: Double? = null,
)

/** Only true right after asking. Wind in km/h, the others in °C and percent. */
data class Extra(val feels: Double?, val humidity: Int?, val wind: Double?)

data class Weather(
    val fetchedAt: Long, val temp: Double, val code: Int, val hours: List<Hour>, val days: List<Day>, val offsetSeconds: Int,
    val extra: Extra = Extra(null, null, null),
) {
    fun isOld(now: Long) = now - fetchedAt !in 0..HOUR

    /** An old result still forecasts the present, which beats showing what it was hours ago. */
    fun tempAt(now: Long) = hourAt(now)?.temp ?: temp
    fun codeAt(now: Long) = hourAt(now)?.code ?: code
    private fun hourAt(now: Long) = if (!isOld(now)) null else hours.lastOrNull { it.at <= now }?.takeIf { now - it.at < HOUR }

    /** Past the end of the forecast there is nothing true left to show. */
    fun covers(now: Long) = !isOld(now) || hourAt(now) != null
    fun hoursFrom(now: Long) = hours.filter { it.at > now }
    fun daysFrom(now: Long) = days.filter { it.at + 24 * HOUR > now }

    companion object {
        const val HOUR = 60 * 60 * 1000L

        /** Reads an Open-Meteo answer. Throws JSONException if anything needed is missing. */
        fun parse(text: String, fetchedAt: Long): Weather {
            val o = JSONObject(text)
            val now = o.getJSONObject("current")
            val hourly = o.getJSONObject("hourly")
            val daily = o.getJSONObject("daily")
            fun ms(from: JSONObject, i: Int) = from.getJSONArray("time").getLong(i) * 1000
            // Answers saved by an older version lack these, and some places have no value for them.
            fun maybe(from: JSONObject, name: String, i: Int) = from.optJSONArray(name)?.optDouble(i)?.takeIf { !it.isNaN() }
            fun maybe(name: String) = now.optDouble(name).takeIf { !it.isNaN() }
            return Weather(
                fetchedAt, now.getDouble("temperature_2m"), now.getInt("weather_code"),
                List(hourly.getJSONArray("time").length()) { i ->
                    Hour(ms(hourly, i), hourly.getJSONArray("temperature_2m").getDouble(i), hourly.getJSONArray("weather_code").getInt(i),
                        maybe(hourly, "precipitation_probability", i)?.roundToInt())
                },
                List(daily.getJSONArray("time").length()) { i ->
                    Day(ms(daily, i), daily.getJSONArray("temperature_2m_max").getDouble(i),
                        daily.getJSONArray("temperature_2m_min").getDouble(i), daily.getJSONArray("weather_code").getInt(i),
                        maybe(daily, "precipitation_probability_max", i)?.roundToInt(), maybe(daily, "sunrise", i)?.let { it.toLong() * 1000 },
                        maybe(daily, "sunset", i)?.let { it.toLong() * 1000 }, maybe(daily, "uv_index_max", i))
                },
                o.optInt("utc_offset_seconds"),
                Extra(maybe("apparent_temperature"), maybe("relative_humidity_2m")?.roundToInt(), maybe("wind_speed_10m")),
            )
        }

        fun degrees(celsius: Double, fahrenheit: Boolean) = "${(if (fahrenheit) celsius * 9 / 5 + 32 else celsius).roundToInt()}°"
    }
}

enum class Sky { CLEAR, MOSTLY_CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, FREEZING_RAIN, SNOW, SHOWERS, STORM }

/** WMO weather codes, as Open-Meteo uses them. */
fun skyOf(code: Int): Sky = when (code) {
    0 -> Sky.CLEAR
    1 -> Sky.MOSTLY_CLEAR
    2 -> Sky.PARTLY_CLOUDY
    45, 48 -> Sky.FOG
    51, 53, 55 -> Sky.DRIZZLE
    61, 63, 65 -> Sky.RAIN
    56, 57, 66, 67 -> Sky.FREEZING_RAIN
    71, 73, 75, 77, 85, 86 -> Sky.SNOW
    80, 81, 82 -> Sky.SHOWERS
    95, 96, 99 -> Sky.STORM
    else -> Sky.CLOUDY
}
