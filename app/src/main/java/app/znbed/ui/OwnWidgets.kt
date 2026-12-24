package app.znbed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.TextView
import app.znbed.R
import app.znbed.data.Event
import app.znbed.logic.AGENDA_ID
import app.znbed.logic.Limits
import app.znbed.logic.NOTE_ID
import app.znbed.logic.WEATHER_ID
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** The widgets znbed draws itself, in your font and color. */
enum class Own(val id: Int, val title: Int, val detail: Int, val height: Int, val limits: Limits) {
    WEATHER(WEATHER_ID, R.string.weather, R.string.weather_own, 112, Limits(minCols = 2, minHeight = 48)),
    AGENDA(AGENDA_ID, R.string.agenda, R.string.agenda_own, 96, Limits(minCols = 3, minHeight = 40)),
    NOTE(NOTE_ID, R.string.note, R.string.note_own, 72, Limits(minCols = 2, minHeight = 48));

    companion object {
        fun of(id: Int) = entries.find { it.id == id }
    }
}

fun clockTime(context: Context, at: Long): String =
    DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

/** "14:30", "Tomorrow 09:00", "Fri", for something that starts at [at]. */
fun whenText(context: Context, at: Long, allDay: Boolean, now: Long): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = when (ChronoUnit.DAYS.between(today, date)) {
        in Long.MIN_VALUE..0L -> if (allDay) context.getString(R.string.today) else ""
        1L -> context.getString(R.string.tomorrow)
        else -> DateTimeFormatter.ofPattern("EEE").format(date)
    }
    return if (allDay) day else if (at <= now) context.getString(R.string.now) else "$day ${clockTime(context, at)}".trim()
}

/** Your next events, as many as fit. */
@SuppressLint("ViewConstructor")
class AgendaView(context: Context, private val style: Style) : View(context) {
    private var events: List<Event> = emptyList()
    private var now = 0L
    private var hint = ""
    private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = this@AgendaView.style.typeface }

    fun show(next: List<Event>, at: Long, message: String) {
        events = next
        now = at
        hint = message
        contentDescription = if (next.isEmpty()) message else next.take(3).joinToString { "${whenText(context, it.begin, it.allDay, now)}, ${title(it)}" }
        invalidate()
    }

    private fun title(e: Event) = e.title.ifBlank { context.getString(R.string.untitled) }

    override fun onDraw(canvas: Canvas) {
        paint.textSize = 15 * resources.displayMetrics.density * resources.configuration.fontScale.coerceIn(1f, 1.4f)
        val row = (paint.descent() - paint.ascent()) * 1.25f
        fun line(text: String, x: Float, y: Float, color: Int, room: Float) {
            paint.color = color
            canvas.drawText(TextUtils.ellipsize(text, paint, room, TextUtils.TruncateAt.END).toString(), x, y - paint.ascent(), paint)
        }
        if (events.isEmpty()) return line(hint, 0f, 0f, style.faint, width.toFloat())
        val shown = events.take((height / row).toInt().coerceAtLeast(1))
        val times = shown.map { whenText(context, it.begin, it.allDay, now) }
        val column = times.maxOf { paint.measureText(it) }.coerceAtMost(width * 0.45f) + 12 * resources.displayMetrics.density
        shown.forEachIndexed { i, e ->
            line(times[i], 0f, i * row, style.faint, column)
            line(title(e), column, i * row, style.ink, width - column)
        }
    }
}

/** A note you write yourself. Tap to edit. */
@SuppressLint("ViewConstructor")
class NoteView(context: Context, private val style: Style) : TextView(context) {
    init {
        style.apply(this, 16f)
        gravity = Gravity.TOP
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    fun show(note: String) {
        text = note.ifBlank { context.getString(R.string.note_hint) }
        setTextColor(if (note.isBlank()) style.faint else style.ink)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { maxLines = (h / lineHeight).coerceAtLeast(1) } // whole lines only
    }
}

