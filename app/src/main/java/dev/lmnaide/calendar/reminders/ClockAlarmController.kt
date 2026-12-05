package dev.lmnaide.calendar.reminders

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.AlarmClock
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.RecurrenceExpander
import dev.lmnaide.calendar.ui.common.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * [sent] is 1 when an alarm went to Clock, and [waiting] counts the due alarms after it.
 * [unavailable] means Clock couldn't be opened.
 */
data class ClockBatch(val sent: Int, val waiting: Int, val unavailable: Boolean = false)

/**
 * Hands Clock every high-importance alarm due within the next 24 hours. Android only lets lmnaide
 * open Clock while it's in front, so this runs when the app opens, after a save, and from the
 * "Add alarms to Clock" notification. Clock keeps only one of several requests sent at once, so
 * each call sends one alarm; when Clock closes, lmnaide resumes and sends the next.
 * Clock owns the alarms afterwards.
 */
class ClockAlarmController(context: Context, private val repository: CalendarRepository) {
    private val prefs = context.getSharedPreferences("clock_alarms", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    /**
     * Set once an alarm goes to Clock and cleared by [clockClosed]. Another request sent before
     * Clock closes would be dropped, so none goes out meanwhile.
     */
    @Volatile private var awaitingClock = false

    /** MainActivity calls this from onResume: Clock has closed and the next alarm can go. */
    fun clockClosed() {
        awaitingClock = false
    }

    /** Alarms Clock can take now that haven't been sent yet. */
    suspend fun pending(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): List<ClockAlarm> {
        val today = now.atZone(zone).toLocalDate()
        val requested = records(REQUESTED)
        return repository.getAllEvents()
            .filter { it.importance == Importance.HIGH }
            .flatMap { event ->
                // An alarm can be due today for an occurrence as far ahead as its earliest notification.
                val reach = (event.reminders.maxOrNull() ?: 0) / (24 * 60) + 2L
                RecurrenceExpander.expand(event, 0, "", today.minusDays(1), today.plusDays(reach), zone)
            }
            .flatMap { ClockAlarmPolicy.alarms(it, zone) }
            .filter { ClockAlarmPolicy.status(it, now, zone) == ClockAlarmStatus.READY }
            .filter { fingerprint(it, zone) !in requested && legacyFingerprint(it, zone) !in requested }
            .sortedBy { it.at.toInstant() }
    }

    suspend fun addDue(context: Context): ClockBatch = mutex.withLock {
        val zone = ZoneId.systemDefault()
        val due = pending(zone = zone)
        val alarm = due.firstOrNull() ?: return@withLock ClockBatch(0, 0)
        if (awaitingClock) return@withLock ClockBatch(0, due.size)
        val waiting = due.size - 1
        withContext(Dispatchers.Main.immediate) {
            // Reading Room may suspend while the user leaves. A blocked background start can fail
            // silently, so don't record it as sent.
            val owner = lifecycleOwner(context)
            if (owner != null && !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                return@withContext ClockBatch(0, due.size, unavailable = true)
            }
            try {
                context.startActivity(intent(alarm))
            } catch (_: ActivityNotFoundException) {
                return@withContext ClockBatch(0, due.size, unavailable = true)
            } catch (_: SecurityException) {
                return@withContext ClockBatch(0, due.size, unavailable = true)
            }
            awaitingClock = true
            // This records a request, not a confirmation: ACTION_SET_ALARM has no success result.
            remember(REQUESTED, fingerprint(alarm, zone))
            ClockBatch(1, waiting)
        }
    }

    /** The Clock alarms for one occurrence of an event, for messages after a save. */
    suspend fun alarmsFor(eventId: Long, instanceId: Long, zone: ZoneId = ZoneId.systemDefault()): List<ClockAlarm> {
        val event = repository.getEvent(eventId) ?: return emptyList()
        val date = if (event.recurrence == Recurrence.NONE) event.localStart(zone).toLocalDate()
        else if (instanceId != 0L) Occurrence.instanceStart(instanceId).toLocalDate() else LocalDate.now(zone)
        val occurrence = RecurrenceExpander.expand(event, 0, "", date, date, zone)
            .firstOrNull { event.recurrence == Recurrence.NONE || instanceId == 0L || it.instanceId == instanceId }
            ?: return emptyList()
        return ClockAlarmPolicy.alarms(occurrence, zone)
    }

    internal fun wasRequested(alarm: ClockAlarm, zone: ZoneId): Boolean =
        records(REQUESTED).let { fingerprint(alarm, zone) in it || legacyFingerprint(alarm, zone) in it }

    internal fun wasPrompted(alarm: ClockAlarm, zone: ZoneId): Boolean = fingerprint(alarm, zone) in records(PROMPTED)

    internal fun markPrompted(alarm: ClockAlarm, zone: ZoneId) = remember(PROMPTED, fingerprint(alarm, zone))

    private fun intent(alarm: ClockAlarm) = Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, alarm.at.hour)
        .putExtra(AlarmClock.EXTRA_MINUTES, alarm.at.minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, label(alarm))
        .putExtra(AlarmClock.EXTRA_VIBRATE, true)
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

    private fun fingerprint(alarm: ClockAlarm, zone: ZoneId): String =
        digest(alarm.occurrence.key, alarm.at.withZoneSameInstant(zone).toInstant().toEpochMilli(), label(alarm))

    private fun digest(key: String, at: Long, label: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$key|$at|$label".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$at|$digest"
    }

    /** 0.0.7-alpha and earlier sent only the 30-minute alarm, with another label. Don't send it twice. */
    private fun legacyFingerprint(alarm: ClockAlarm, zone: ZoneId): String? {
        if (alarm.minutes != ClockAlarmPolicy.MINUTES_BEFORE) return null
        val occurrence = alarm.occurrence
        val label = "${occurrence.event.title.ifBlank { "(No title)" }} — 30 min before (${occurrence.startDate})"
        return digest(occurrence.key, alarm.at.withZoneSameInstant(zone).toInstant().toEpochMilli(), label)
    }

    /** "Dentist, 30 minutes before, Dec 6" */
    private fun label(alarm: ClockAlarm): String {
        val occurrence = alarm.occurrence
        val reminder = Fmt.reminder(alarm.minutes, occurrence.allDay, use24h = false).replaceFirstChar { it.lowercase() }
        return "${occurrence.event.title.ifBlank { "(No title)" }}, $reminder, ${occurrence.startDate.format(DAY)}"
    }

    private tailrec fun lifecycleOwner(context: Context): LifecycleOwner? = when (context) {
        is LifecycleOwner -> context
        is ContextWrapper -> if (context.baseContext !== context) lifecycleOwner(context.baseContext) else null
        else -> null
    }

    private fun records(key: String): Set<String> = prefs.getStringSet(key, emptySet()).orEmpty()

    /** Records start with the alarm's epoch millis, so passed alarms are dropped as new ones arrive. */
    private fun remember(key: String, value: String) {
        val now = Instant.now().toEpochMilli()
        prefs.edit { putStringSet(key, records(key).filter { (it.substringBefore('|').toLongOrNull() ?: 0) > now }.toSet() + value) }
    }

    private companion object {
        const val REQUESTED = "requested"
        const val PROMPTED = "prompted"
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
    }
}
