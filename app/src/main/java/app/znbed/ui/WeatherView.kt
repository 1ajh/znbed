package app.znbed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.format.DateFormat
import android.view.View
import app.znbed.R
import app.znbed.logic.Sky
import app.znbed.logic.Weather
import app.znbed.logic.Weather.Companion.degrees
import app.znbed.logic.skyOf
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val words = mapOf(
    Sky.CLEAR to R.string.sky_clear, Sky.MOSTLY_CLEAR to R.string.sky_mostly_clear, Sky.PARTLY_CLOUDY to R.string.sky_partly,
    Sky.CLOUDY to R.string.sky_cloudy, Sky.FOG to R.string.sky_fog, Sky.DRIZZLE to R.string.sky_drizzle, Sky.RAIN to R.string.sky_rain,
    Sky.FREEZING_RAIN to R.string.sky_freezing, Sky.SNOW to R.string.sky_snow, Sky.SHOWERS to R.string.sky_showers, Sky.STORM to R.string.sky_storm,
)

fun skyWord(context: Context, code: Int) = context.getString(words.getValue(skyOf(code)))

/** "41° Cloudy", plus its age once it is a few hours old. */
fun weatherLine(context: Context, w: Weather, now: Long, fahrenheit: Boolean): String {
    val line = "${degrees(w.tempAt(now), fahrenheit)} ${skyWord(context, w.codeAt(now))}"
    val hours = ((now - w.fetchedAt) / Weather.HOUR).toInt()
    return if (hours < 2) line else "$line · " + context.getString(R.string.hours_ago, hours)
}

/** znbed's own weather widget, in your font. It shows more the more room you give it. */
@SuppressLint("ViewConstructor")
class WeatherView(context: Context, private val style: Style) : View(context) {
    private var weather: Weather? = null
    private var now = 0L
    private var fahrenheit = false
    private var hint = ""
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = this@WeatherView.style.typeface }

    fun show(w: Weather?, at: Long, inFahrenheit: Boolean, message: String) {
        weather = w
        now = at
        fahrenheit = inFahrenheit
        hint = message
        contentDescription = if (w == null) message else {
            val today = w.daysFrom(at).firstOrNull()
            weatherLine(context, w, at, fahrenheit) + today?.let { ", ${deg(it.high)} / ${deg(it.low)}" }.orEmpty()
        }
        invalidate()
    }

    private fun deg(c: Double) = degrees(c, fahrenheit)

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val scale = resources.configuration.fontScale.coerceIn(1f, 1.4f) * d
        val wide = width / d
        val tall = height / d

        /** Draws text with its top at [top], shrinking it if it is wider than [room]. Returns its bottom. */
        fun text(s: String, x: Float, top: Float, size: Float, color: Int = style.ink, align: Paint.Align = Paint.Align.LEFT, room: Float = width.toFloat()): Float {
            paint.color = color
            paint.textAlign = align
            paint.textSize = size * scale
            val w = paint.measureText(s)
            if (w > room) paint.textSize *= room / w
            canvas.drawText(s, x, top - paint.ascent(), paint)
            return top + paint.descent() - paint.ascent()
        }

        val w = weather
        if (w == null) {
            text(hint, 0f, 0f, 15f, style.faint)
            return
        }
        val zone = ZoneOffset.ofTotalSeconds(w.offsetSeconds)
        fun name(at: Long, pattern: String) = DateTimeFormatter.ofPattern(pattern).format(Instant.ofEpochMilli(at).atOffset(zone))
        val today = w.daysFrom(now).firstOrNull()
        val range = today?.let { "${deg(it.high)} / ${deg(it.low)}" }.orEmpty()
        val sky = skyWord(context, w.codeAt(now))

        val big = if (tall < 70) 28f else 40f
        var y = text(deg(w.tempAt(now)), 0f, 0f, big)
        val side = paint.measureText(deg(w.tempAt(now))) + 12 * d
        if (wide >= 180) { // beside the temperature
            val line = 20 * scale
            val middle = (y / 2).coerceAtLeast(line)
            y = maxOf(y, middle + line)
            text(sky, side, middle - line, 15f, room = width - side)
            text(range, side, middle, 14f, style.faint, room = width - side)
        } else {
            if (y + 20 * scale <= height) y = text(sky, 0f, y, 15f)
            if (y + 19 * scale <= height) y = text(range, 0f, y, 14f, style.faint)
        }

        if (height - y < 46 * scale) return // too little for a forecast
        if (wide >= 180 && height - y >= 46 * scale) {
            y += 6 * d
            val pattern = if (DateFormat.is24HourFormat(context)) "HH" else "h a"
            val count = (wide / 48).toInt().coerceIn(3, 8)
            val cell = width / count.toFloat()
            w.hoursFrom(now).take(count).forEachIndexed { i, h ->
                val x = cell * (i + 0.5f)
                val under = text(name(h.at, pattern), x, y, 12f, style.faint, Paint.Align.CENTER, cell)
                text(deg(h.temp), x, under, 15f, align = Paint.Align.CENTER, room = cell)
            }
            y += 38 * scale
        }
        val row = 21 * scale
        for (day in w.daysFrom(now).drop(1)) {
            if (y + row > height) break
            text(name(day.at, "EEE"), 0f, y, 14f)
            if (wide >= 180) text(skyWord(context, day.code), 48 * scale, y, 14f, style.faint, room = width - 130 * scale)
            text("${deg(day.high)} / ${deg(day.low)}", width.toFloat(), y, 14f, align = Paint.Align.RIGHT)
            y += row
        }
    }
}
