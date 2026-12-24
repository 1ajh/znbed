package app.znbed.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.znbed.R
import app.znbed.ZnbedApp
import app.znbed.data.Backdrop
import app.znbed.data.WeatherAt
import app.znbed.logic.Hour
import app.znbed.logic.Weather
import app.znbed.logic.Weather.Companion.degrees
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** The whole forecast, opened by tapping the weather. Works offline from the last answer. */
class WeatherActivity : Activity() {
    private val app get() = application as ZnbedApp
    private lateinit var style: Style
    private lateinit var body: LinearLayout
    private fun dp(v: Int) = style.dp(v)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        style = Style(this, app.config.look.copy(backdrop = Backdrop.BLACK))
        fun button(image: Int, says: Int, action: () -> Unit) = ImageView(this).apply {
            setImageResource(image)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(says)
            Style.touchable(this)
            setOnClickListener { action() }
        }
        val prefs = app.config.weather
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(button(R.drawable.ic_back, R.string.back, ::finish), LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(style.text(22f).apply {
                text = if (prefs.at == WeatherAt.CITY) prefs.city else getString(R.string.my_area)
                isAccessibilityHeading = true
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(button(R.drawable.ic_settings, R.string.weather_settings) {
                startActivity(Intent(context, SettingsActivity::class.java).putExtra(SettingsActivity.PAGE, SettingsActivity.Page.WEATHER.name))
                finish()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(20)) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            }
        })
    }

    override fun onStart() {
        super.onStart()
        render()
        app.weather.refresh(app.config.weather) { if (!isDestroyed) render() }
    }

    private fun render() {
        body.removeAllViews()
        val prefs = app.config.weather
        val now = app.weather.now()
        val w = app.weather.current(prefs)
        if (w == null) {
            body.addView(style.text(17f).apply { setText(R.string.weather_waiting) })
            return
        }
        fun deg(c: Double) = degrees(c, prefs.fahrenheit)
        val zone = ZoneOffset.ofTotalSeconds(w.offsetSeconds)
        fun name(at: Long, pattern: String) = DateTimeFormatter.ofPattern(pattern).format(Instant.ofEpochMilli(at).atOffset(zone))
        val clock = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a"
        val days = w.daysFrom(now)
        val today = days.firstOrNull()
        val fresh = w.extra.takeIf { !w.isOld(now) }

        body.addView(style.text(64f).apply { text = deg(w.tempAt(now)); includeFontPadding = false })
        body.addView(style.text(20f).apply { text = skyWord(context, w.codeAt(now)) })
        body.addView(style.text(15f).apply {
            setTextColor(style.faint)
            text = listOfNotNull(
                fresh?.feels?.let { getString(R.string.feels_like, deg(it)) },
                today?.let { "${deg(it.high)} / ${deg(it.low)}" },
                ((now - w.fetchedAt) / Weather.HOUR).toInt().takeIf { it >= 2 }?.let { getString(R.string.hours_ago, it) },
            ).joinToString(" · ")
        })

        val hours = w.hoursFrom(now).take(24)
        if (hours.size > 2) {
            heading(if (hours.any { it.rain != null }) R.string.next_hours_rain else R.string.next_hours)
            body.addView(HoursView(this, style, hours, ::deg) { name(it, if (DateFormat.is24HourFormat(this)) "HH" else "h a") },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(if (hours.any { it.rain != null }) 148 else 108)))
        }

        heading(R.string.next_days)
        val low = days.minOfOrNull { it.low } ?: 0.0
        val high = days.maxOfOrNull { it.high } ?: 0.0
        days.forEachIndexed { i, day ->
            body.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                fun cell(value: String, weight: Float, side: Int = Gravity.START, color: Int = style.ink) = addView(style.text(15f).apply {
                    text = value; setTextColor(color); gravity = side; maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, weight))
                cell(if (i == 0) getString(R.string.today) else name(day.at, "EEE"), 1.1f)
                cell(skyWord(context, day.code), 2.1f, color = style.faint)
                cell(day.rain?.takeIf { it >= 10 }?.let { "$it%" }.orEmpty(), 0.8f, color = style.faint)
                cell(deg(day.low), 0.7f, Gravity.END, style.faint)
                addView(RangeView(context, style, day.low, day.high, low, high), LinearLayout.LayoutParams(0, dp(4), 1.5f).apply { setMargins(dp(8), 0, dp(8), 0) })
                cell(deg(day.high), 0.7f)
            })
        }

        val facts = listOfNotNull(
            fresh?.wind?.let { R.string.wind to if (prefs.fahrenheit) "${(it / 1.609).roundToInt()} mph" else "${it.roundToInt()} km/h" },
            fresh?.humidity?.let { R.string.humidity to "$it%" },
            today?.uv?.let { R.string.uv to it.roundToInt().toString() },
            today?.sunrise?.let { R.string.sunrise to name(it, clock) },
            today?.sunset?.let { R.string.sunset to name(it, clock) },
        )
        if (facts.isNotEmpty()) heading(R.string.right_now)
        facts.chunked(3).forEach { row ->
            body.addView(LinearLayout(this).apply {
                (0 until 3).forEach { i ->
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        row.getOrNull(i)?.let { (title, value) ->
                            addView(style.text(13f).apply { setText(title); setTextColor(style.faint) })
                            addView(style.text(18f).apply { text = value; maxLines = 1 })
                        }
                        setPadding(0, 0, 0, dp(12))
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                }
            })
        }

        otherApp()?.let { (open, label) ->
            body.addView(style.text(16f).apply {
                text = getString(R.string.open_app, label)
                gravity = Gravity.CENTER
                minHeight = dp(48)
                background = Style.rounded(context, Style.SURFACE, 24)
                Style.touchable(this)
                setOnClickListener { try { startActivity(open) } catch (_: RuntimeException) { visibility = View.GONE } }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        body.addView(style.text(12f).apply { setText(R.string.weather_credit); setTextColor(style.faint); setPadding(0, dp(16), 0, 0) })
    }

    private fun heading(title: Int) = body.addView(style.text(13f).apply {
        setText(title)
        setTextColor(style.faint)
        isAccessibilityHeading = true
        setPadding(0, dp(24), 0, dp(8))
    })

    /** The phone's own weather app, such as Samsung Weather, if it has one that can be opened. */
    private fun otherApp(): Pair<Intent, CharSequence>? {
        val any = Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_WEATHER")
        val open = packageManager.getLaunchIntentForPackage(SAMSUNG) ?: any
        val found = packageManager.resolveActivity(open, 0)?.activityInfo ?: return null
        if (!found.exported) return null
        return open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) to found.applicationInfo.loadLabel(packageManager)
    }

    private companion object { const val SAMSUNG = "com.sec.android.daemonapp" }
}

/** A day's temperatures as part of the whole week's range. */
@SuppressLint("ViewConstructor")
private class RangeView(context: Context, private val style: Style, low: Double, high: Double, least: Double, most: Double) : View(context) {
    private val span = (most - least).coerceAtLeast(1.0)
    private val from = ((low - least) / span).toFloat()
    private val to = ((high - least) / span).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint.apply { color = Style.SURFACE })
        val left = from * (width - height)
        canvas.drawRoundRect(left, 0f, maxOf(to * width, left + height), height.toFloat(), r, r, paint.apply { color = this@RangeView.style.ink })
    }
}

/** Temperature as a line, with the chance of rain as bars under it. */
@SuppressLint("ViewConstructor")
private class HoursView(context: Context, private val style: Style, private val hours: List<Hour>, private val deg: (Double) -> String, private val name: (Long) -> String) : View(context) {
    private val d = resources.displayMetrics.density
    private val small = 12 * d * resources.configuration.fontScale.coerceIn(1f, 1.3f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = this@HoursView.style.typeface; textSize = small; textAlign = Paint.Align.CENTER }

    init {
        contentDescription = hours.filterIndexed { i, _ -> i % 3 == 0 }.joinToString { h -> "${name(h.at)} ${deg(h.temp)}" + h.rain?.let { " $it%" }.orEmpty() }
    }

    override fun onDraw(canvas: Canvas) {
        val step = width / hours.size.toFloat()
        fun x(i: Int) = step * (i + 0.5f)
        val low = hours.minOf { it.temp }
        val span = (hours.maxOf { it.temp } - low).coerceAtLeast(1.0)
        val rain = hours.any { it.rain != null }
        val top = small * 1.8f
        val names = height - small * 0.4f
        val floor = names - small * 1.3f
        val bottom = if (rain) floor - 44 * d else floor - 4 * d
        fun y(t: Double) = (bottom - (t - low) / span * (bottom - top)).toFloat()

        val line = Path()
        hours.forEachIndexed { i, h -> if (i == 0) line.moveTo(x(i), y(h.temp)) else line.lineTo(x(i), y(h.temp)) }
        canvas.drawPath(line, paint.apply { color = this@HoursView.style.ink; this.style = Paint.Style.STROKE; strokeWidth = 2 * d; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
        paint.style = Paint.Style.FILL
        hours.forEachIndexed { i, h ->
            h.rain?.let { chance ->
                val tall = 24 * d * chance / 100
                canvas.drawRoundRect(x(i) - step * 0.35f, floor - tall, x(i) + step * 0.35f, floor, 2 * d, 2 * d, paint.apply { color = this@HoursView.style.faint; alpha = 110 })
            }
            if (i % 3 != 1) return@forEachIndexed
            canvas.drawText(deg(h.temp), x(i), y(h.temp) - 7 * d, paint.apply { color = this@HoursView.style.ink })
            canvas.drawText(name(h.at), x(i), names, paint.apply { color = this@HoursView.style.faint })
            h.rain?.takeIf { it >= 10 }?.let { canvas.drawText("$it%", x(i), floor - 24 * d * it / 100 - 3 * d, paint) }
        }
    }
}
