package app.znbed.data

import android.Manifest
import android.app.AlarmManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Instances
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Executor

/** [id] is the calendar's own number, to open the event with. Times are in ms. */
data class Event(val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean)

/** What's next: your alarm and your calendar. Read when home opens; nothing is stored. */
class Tidbits(private val context: Context, private val io: Executor) {
    private val main = Handler(Looper.getMainLooper())

    var alarm: Long? = null
        private set
    var events: List<Event> = emptyList()
        private set

    fun mayReadCalendar() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun refresh(wantAlarm: Boolean, wantEvents: Boolean, done: () -> Unit) = io.execute {
        val now = System.currentTimeMillis()
        val nextAlarm = if (wantAlarm) context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime else null
        val nextEvents = if (wantEvents && mayReadCalendar()) read(now) else emptyList()
        main.post {
            alarm = nextAlarm
            events = nextEvents
            done()
        }
    }

    private fun read(now: Long): List<Event> = try {
        val range = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(range, now)
        ContentUris.appendId(range, now + WEEK)
        val columns = arrayOf(Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY)
        val wanted = "${Instances.VISIBLE} = 1 AND IFNULL(${Instances.STATUS}, 0) != ${Instances.STATUS_CANCELED} AND " +
            "IFNULL(${Instances.SELF_ATTENDEE_STATUS}, 0) != ${Attendees.ATTENDEE_STATUS_DECLINED}"
        context.contentResolver.query(range.build(), columns, wanted, null, "${Instances.BEGIN} ASC")?.use { c ->
            val found = ArrayList<Event>()
            while (c.moveToNext() && found.size < MAX_EVENTS) {
                val allDay = c.getInt(4) == 1
                val event = Event(c.getLong(0), c.getString(1).orEmpty(), local(c.getLong(2), allDay), local(c.getLong(3), allDay), allDay)
                if (event.end > now) found += event
            }
            found.sortedBy { it.begin }
        }.orEmpty()
    } catch (e: RuntimeException) { // whatever the calendar app throws
        Log.w("znbed", "Can't read the calendar", e)
        emptyList()
    }

    companion object {
        private const val WEEK = 7 * 24 * 60 * 60 * 1000L
        private const val MAX_EVENTS = 20

        /** All-day events are stored as midnight in UTC, whatever zone you are in. */
        fun local(at: Long, allDay: Boolean, zone: ZoneId = ZoneId.systemDefault()): Long =
            if (!allDay) at else Instant.ofEpochMilli(at).atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
