package dev.lmnaide.calendar.reminders

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.app.NotificationManager
import android.app.Notification
import android.provider.AlarmClock
import androidx.room.Room
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.lmnaide.calendar.container
import dev.lmnaide.calendar.data.AppDatabase
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Uses an isolated database and captures the native handoff without modifying the device's Clock. */
@RunWith(AndroidJUnit4::class)
class ClockAlarmDeviceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var repo: CalendarRepository
    private lateinit var context: CapturingContext
    private lateinit var controller: ClockAlarmController
    private var calendarId = 0L

    private class CapturingContext(base: Context) : ContextWrapper(base) {
        private val prefix = "clock-test-${UUID.randomUUID()}-"
        val launches = mutableListOf<Intent>()
        var unavailable = false
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences(prefix + name, mode)
        override fun startActivity(intent: Intent) {
            if (unavailable) throw ActivityNotFoundException("Test device has no Clock handler")
            launches += Intent(intent)
        }
    }

    @Before fun setUp() = runBlocking {
        context = CapturingContext(InstrumentationRegistry.getInstrumentation().targetContext)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, "android.permission.POST_NOTIFICATIONS")
        }
        // These tests cover the foreground and notification paths. With "Display over other apps"
        // allowed, the scheduler would send alarms in the background instead.
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW deny").close()
        // The app reschedules once its events load at startup, with its own empty database, and
        // shares the "Add alarms to Clock" notification. That first run writes last_run, so wait
        // for it, then queue behind it, so it can't cancel a notification a test posts.
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        withTimeoutOrNull(10_000) { while (!app.getSharedPreferences("reminders", 0).contains("last_run")) delay(50) }
        app.container.reminders.reschedule()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repo = CalendarRepository({ db }, scope)
        repo.ensureDefaults()
        calendarId = repo.getAllCalendars().first().id
        controller = ClockAlarmController(context, repo)
    }

    @After fun tearDown() {
        scope.cancel()
        db.close()
    }

    private suspend fun event(start: LocalDateTime = LocalDateTime.now().plusHours(2).withSecond(0).withNano(0)): EventEntity {
        val draft = EventEntity(calendarId = calendarId, title = "Clock integration", importance = Importance.HIGH,
            start = EventEntity.toStored(start, false), end = EventEntity.toStored(start.plusHours(1), false))
        return draft.copy(id = repo.saveEvent(draft))
    }

    private fun EventEntity.instance() = localStart().toEpochSecond(ZoneOffset.UTC)

    /** Each send follows Clock closing, as when MainActivity resumes. */
    private suspend fun send(): ClockBatch {
        controller.clockClosed()
        return controller.addDue(context)
    }

    @Test fun nativeIntentContainsThirtyMinuteTimeAndDeduplicatesAcrossControllerRestart() = runBlocking {
        val event = event()
        assertEquals(ClockBatch(1, 0), send())
        val intent = context.launches.single()
        val at = event.localStart().minusMinutes(30)
        assertEquals(AlarmClock.ACTION_SET_ALARM, intent.action)
        assertEquals(at.hour, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(at.minute, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
        assertTrue(intent.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, false))
        assertFalse(intent.hasExtra(AlarmClock.EXTRA_DAYS))
        assertTrue(intent.getStringExtra(AlarmClock.EXTRA_MESSAGE)!!.contains(event.title))
        assertEquals(ClockBatch(0, 0), ClockAlarmController(context, repo).addDue(context))
        assertEquals(1, context.launches.size)
    }

    @Test fun everyNotificationTimeWithinADayIsSentOneAtATime() = runBlocking {
        val event = event()
        repo.saveEvent(event.copy(reminders = listOf(60, 7 * 24 * 60)))
        // Clock keeps only one of several requests sent at once.
        assertEquals(ClockBatch(1, 1), send())
        assertEquals(ClockBatch(1, 0), send())
        assertEquals(ClockBatch(0, 0), send())
        val times = context.launches.map { it.getIntExtra(AlarmClock.EXTRA_HOUR, -1) * 60 + it.getIntExtra(AlarmClock.EXTRA_MINUTES, -1) }
        val start = event.localStart()
        assertEquals(listOf(start.minusMinutes(60), start.minusMinutes(30)).map { it.hour * 60 + it.minute }, times)
    }

    @Test fun nothingElseGoesOutUntilClockCloses() = runBlocking {
        val event = event()
        repo.saveEvent(event.copy(reminders = listOf(60)))
        assertEquals(ClockBatch(1, 1), send())
        // A double tap or a save while Clock is open would otherwise be dropped by Clock.
        assertEquals(ClockBatch(0, 1), controller.addDue(context))
        assertEquals(1, context.launches.size)
        assertEquals(ClockBatch(1, 0), send())
    }

    @Test fun unavailableClockCanBeRetriedAndDoesNotRecordSuccess() = runBlocking {
        event()
        context.unavailable = true
        assertEquals(ClockBatch(0, 1, unavailable = true), send())
        context.unavailable = false
        assertEquals(ClockBatch(1, 0), send())
    }

    @Test fun leavingActivityDuringLoadDoesNotRecordABlockedBackgroundLaunch() = runBlocking {
        event()
        val paused = object : ContextWrapper(context), LifecycleOwner {
            override val lifecycle: Lifecycle = LifecycleRegistry.createUnsafe(this)
            override fun startActivity(intent: Intent) = error("Must not launch from a paused activity")
        }
        assertEquals(ClockBatch(0, 1, unavailable = true), controller.addDue(paused))
        assertEquals(ClockBatch(1, 0), send())
    }

    @Test fun lowerPriorityCompletedAndDeletedItemsAreNotSent() = runBlocking {
        val event = event()
        repo.saveEvent(event.copy(importance = Importance.LOW))
        assertEquals(0, send().sent)
        repo.saveEvent(event.copy(kind = EventKind.TASK, completions = listOf(event.localStart().toLocalDate().toEpochDay())))
        assertEquals(0, send().sent)
        repo.deleteEvent(event)
        assertEquals(0, send().sent)
        assertTrue(context.launches.isEmpty())
    }

    @Test fun laterDatesAndPastTimesNeverLaunchClock() = runBlocking {
        event(LocalDateTime.now().plusDays(5))
        event(LocalDateTime.now().minusHours(1))
        assertEquals(0, send().sent)
        assertTrue(context.launches.isEmpty())
    }

    @Test fun skippedRecurringOccurrenceIsNotSent() = runBlocking {
        val event = event().copy(recurrence = Recurrence.DAILY)
        repo.saveEvent(event.copy(exceptions = listOf(event.localStart().toLocalDate().toEpochDay())))
        assertEquals(0, send().sent)
        assertTrue(context.launches.isEmpty())
    }

    @Test fun changingTimeCreatesANewRequestButChangingNotesDoesNot() = runBlocking {
        val event = event()
        assertEquals(1, send().sent)
        repo.saveEvent(event.copy(description = "Updated notes"))
        assertEquals(0, send().sent)
        repo.saveEvent(event.copy(start = event.start + 3_600_000, end = event.end + 3_600_000))
        assertEquals(1, send().sent)
        assertEquals(2, context.launches.size)
    }

    @Test fun highItemWithoutConfiguredRemindersStillPostsThirtyMinuteReminder() = runBlocking {
        val event = event(LocalDateTime.now().plusMinutes(30).minusSeconds(5))
        context.getSharedPreferences("reminders", 0).edit()
            .putLong("last_run", System.currentTimeMillis() - 30_000).commit()
        val scheduler = ReminderScheduler(context, repo, SettingsRepository(context), controller)
        scheduler.fireDue()
        val manager = context.getSystemService(NotificationManager::class.java)
        val key = "${event.id}@${event.instance()}"
        val posted = posted(manager, shown = true) { it.tag == null && it.id == key.hashCode() }.single()
        assertEquals("High importance: ${event.title}", posted.notification.extras.getString(Notification.EXTRA_TITLE))
        manager.cancel(key.hashCode())
    }

    @Test fun oneSetupNotificationListsDueAlarmsAndGoesAwayOnceNothingIsDue() = runBlocking {
        val event = event()
        repo.saveEvent(event.copy(reminders = listOf(60)))
        val scheduler = ReminderScheduler(context, repo, SettingsRepository(context), controller)
        val manager = context.getSystemService(NotificationManager::class.java)
        scheduler.reschedule()
        val posted = posted(manager, shown = true) { it.tag == "clock_setup" }.single()
        assertEquals("Add 2 alarms to Clock", posted.notification.extras.getString(Notification.EXTRA_TITLE))
        scheduler.reschedule()
        assertEquals(posted.postTime, posted(manager, shown = true) { it.tag == "clock_setup" }.single().postTime)
        repo.deleteEvent(event)
        scheduler.reschedule()
        assertTrue(posted(manager, shown = false) { it.tag == "clock_setup" }.isEmpty())
    }

    /** The system posts and cancels notifications asynchronously, so wait up to 2 s for the change. */
    private fun posted(
        manager: NotificationManager, shown: Boolean, match: (android.service.notification.StatusBarNotification) -> Boolean,
    ): List<android.service.notification.StatusBarNotification> {
        repeat(20) {
            val found = manager.activeNotifications.filter(match)
            if (found.isNotEmpty() == shown) return found
            Thread.sleep(100)
        }
        return manager.activeNotifications.filter(match)
    }
}
