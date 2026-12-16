package dev.lmnaide.calendar.reminders

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Hands Clock every high-importance alarm due within the next 24 hours. Android lets lmnaide open
 * Clock while it's in front: when the app opens, after a save, and from the "Add alarms to Clock"
 * notification. With "Display over other apps" allowed, [addDueInBackground] also sends them with
 * no lmnaide screen open. Clock keeps only one of several requests sent at once, so each call sends
 * one alarm, and the next waits until Clock closes or [CLOCK_GAP_MS] passes.
 * Clock owns the alarms afterwards.
 */
class ClockAlarmController(context: Context, private val repository: CalendarRepository) {
    private val prefs = context.getSharedPreferences("clock_alarms", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    /**
     * Elapsed time when the last alarm went to Clock, cleared by [clockClosed]. Another request
     * sent before Clock closes would be dropped, so none goes out meanwhile.
     */
    @Volatile private var sentAt = 0L

    /** Whether lmnaide's own screen sent the last alarm, so its resume means Clock has closed. */
    @Volatile private var sentInFront = false

    /** Incremented whenever a Clock alarm is recorded as sent, so open screens refresh live. */
    private val mutableRevisions = MutableStateFlow(0)
    val revisions: StateFlow<Int> = mutableRevisions.asStateFlow()

    /** Set by MainActivity. While lmnaide is in front, [addDue] sends alarms and the background waits. */
    @Volatile var inFront = false

    /**
     * MainActivity calls this from onResume. After a send from lmnaide's screen, Clock has closed
     * and the next alarm can go. A background send still gets its full [CLOCK_GAP_MS].
     */
    fun clockClosed() {
        if (sentInFront) sentAt = 0L
    }

    private fun clockOpen() = sentAt != 0L && SystemClock.elapsedRealtime() - sentAt < CLOCK_GAP_MS

    /** Android lets an app open Clock from the background only with "Display over other apps". */
    fun canAddInBackground(context: Context): Boolean = Settings.canDrawOverlays(context)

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
        if (clockOpen()) return@withLock ClockBatch(0, due.size)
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
            sentAt = SystemClock.elapsedRealtime()
            sentInFront = true
            // This records a request, not a confirmation: ACTION_SET_ALARM has no success result.
            remember(REQUESTED, fingerprint(alarm, zone))
            ClockBatch(1, waiting)
        }
    }

    /**
     * Sends the next due alarm while no lmnaide screen is open. Since Android 15 a background start
     * needs a visible overlay window as well as the permission, so a transparent 1 px overlay shows
     * while Clock opens.
     */
    suspend fun addDueInBackground(context: Context): ClockBatch = mutex.withLock {
        val zone = ZoneId.systemDefault()
        val due = pending(zone = zone)
        val alarm = due.firstOrNull() ?: return@withLock ClockBatch(0, 0)
        if (!canAddInBackground(context)) return@withLock ClockBatch(0, due.size, unavailable = true)
        // Opening Clock over lmnaide would interrupt whatever the user is doing in it.
        if (inFront || clockOpen()) return@withLock ClockBatch(0, due.size)
        val app = context.applicationContext
        val windows = app.getSystemService(WindowManager::class.java)
            ?: return@withLock ClockBatch(0, due.size, unavailable = true)
        withContext(Dispatchers.Main.immediate) {
            val overlay = View(app)
            try {
                windows.addView(overlay, WindowManager.LayoutParams(
                    1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT,
                ).apply { gravity = Gravity.TOP or Gravity.START })
            } catch (_: RuntimeException) {
                // The permission was revoked, or the system refused the window.
                return@withContext ClockBatch(0, due.size, unavailable = true)
            }
            try {
                // The window server has to show the overlay before it counts for the launch.
                delay(OVERLAY_SETTLE_MS)
                // Re-check after settling: lmnaide may have come to the front or another alarm may have gone out.
                if (inFront || clockOpen()) return@withContext ClockBatch(0, due.size)
                context.startActivity(intent(alarm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                sentAt = SystemClock.elapsedRealtime()
                sentInFront = false
                // This records a request, not a confirmation: ACTION_SET_ALARM has no success result.
                remember(REQUESTED, fingerprint(alarm, zone))
                // Clock checks the launch as it starts, so keep the overlay up a moment longer.
                delay(OVERLAY_SETTLE_MS)
                ClockBatch(1, due.size - 1)
            } catch (_: ActivityNotFoundException) {
                ClockBatch(0, due.size, unavailable = true)
            } catch (_: SecurityException) {
                ClockBatch(0, due.size, unavailable = true)
            } finally {
                runCatching { windows.removeView(overlay) }
            }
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
        if (key == REQUESTED) mutableRevisions.value++
    }

    companion object {
        /** How long Clock gets to take one alarm before the next is sent without lmnaide resuming. */
        const val CLOCK_GAP_MS = 5_000L
        private const val OVERLAY_SETTLE_MS = 500L

        /** Android's page for "Display over other apps", which lets lmnaide open Clock in the background. */
        fun backgroundPermissionIntent(context: Context): Intent =
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        private const val REQUESTED = "requested"
        private const val PROMPTED = "prompted"
        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
    }
}
