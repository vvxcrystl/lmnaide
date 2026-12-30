package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class FutureCalendarRemindersTest {
    private val zone: ZoneId = ZoneId.of("America/Toronto")
    private val now: Instant = LocalDateTime.parse("2026-12-05T14:00").atZone(zone).toInstant()

    private fun calendar(id: Long = 1, defaultReminders: List<Int>? = null) = CalendarEntity(
        id = id,
        name = "Work",
        color = 0,
        defaultReminders = defaultReminders,
    )

    private fun timedEvent(
        id: Long,
        start: String,
        calendarId: Long = 1,
        reminders: List<Int> = listOf(30),
        recurrence: Recurrence = Recurrence.NONE,
        recurrenceUntil: LocalDate? = null,
        exceptions: List<LocalDate> = emptyList(),
        kind: EventKind = EventKind.EVENT,
        durationHours: Long = 1,
    ): EventEntity {
        val startLocal = LocalDateTime.parse(start)
        val endLocal = startLocal.plusHours(durationHours)
        return EventEntity(
            id = id,
            calendarId = calendarId,
            title = "Event $id",
            start = EventEntity.toStored(startLocal, allDay = false, zone = zone),
            end = EventEntity.toStored(endLocal, allDay = false, zone = zone),
            allDay = false,
            recurrence = recurrence,
            recurrenceUntil = recurrenceUntil?.toEpochDay(),
            exceptions = exceptions.map(LocalDate::toEpochDay),
            reminders = reminders,
            kind = kind,
        )
    }

    private fun allDayEvent(
        id: Long,
        date: String,
        calendarId: Long = 1,
        reminders: List<Int> = listOf(30),
        days: Long = 1,
    ): EventEntity {
        val startLocal = LocalDate.parse(date).atStartOfDay()
        val endLocal = startLocal.plusDays(days)
        return EventEntity(
            id = id,
            calendarId = calendarId,
            title = "All day $id",
            start = EventEntity.toStored(startLocal, allDay = true, zone = zone),
            end = EventEntity.toStored(endLocal, allDay = true, zone = zone),
            allDay = true,
            reminders = reminders,
        )
    }

    @Test
    fun updatesFutureEventsOnlyAndSkipsPastTasksAndOtherCalendars() {
        val previous = calendar(defaultReminders = null)
        val updated = calendar(defaultReminders = listOf(15, 60))
        val events = listOf(
            timedEvent(id = 1, start = "2026-12-05T13:00"), // past timed
            timedEvent(id = 2, start = "2026-12-05T15:00"), // future timed today
            timedEvent(id = 3, start = "2026-12-06T09:00", reminders = listOf(15, 60)), // already matches
            timedEvent(id = 4, start = "2026-12-06T09:00", kind = EventKind.TASK, reminders = listOf(0)), // task
            timedEvent(id = 5, start = "2026-12-06T09:00", calendarId = 2), // other calendar
        )

        val result = futureEventsNeedingReminderUpdate(previous, updated, events, appDefaultReminderMinutes = 30, now = now, zone = zone)

        assertEquals(listOf(2L), result.map { it.id })
        assertEquals(listOf(15, 60), result.single().reminders)
    }

    @Test
    fun allDayEventsFollowNineAmReminderAnchor() {
        val previous = calendar(defaultReminders = listOf(30))
        val updated = calendar(defaultReminders = listOf(10))
        val todayAllDay = allDayEvent(id = 1, date = "2026-12-05")
        val tomorrowAllDay = allDayEvent(id = 2, date = "2026-12-06")

        // At 14:00, today's 9:00 anchor has passed, so only tomorrow's all-day event updates.
        val afternoon = futureEventsNeedingReminderUpdate(previous, updated, listOf(todayAllDay, tomorrowAllDay), 30, now, zone)
        assertEquals(listOf(2L), afternoon.map { it.id })

        // At 08:00, today's 9:00 anchor is still in the future, so both update.
        val morning = LocalDateTime.parse("2026-12-05T08:00").atZone(zone).toInstant()
        val morningResult = futureEventsNeedingReminderUpdate(previous, updated, listOf(todayAllDay, tomorrowAllDay), 30, morning, zone)
        assertEquals(listOf(1L, 2L), morningResult.map { it.id })
    }

    @Test
    fun recurringEventsUpdateOnlyWhenFutureOccurrenceExists() {
        val previous = calendar(defaultReminders = listOf(30))
        val updated = calendar(defaultReminders = listOf(5))
        val ongoing = timedEvent(id = 1, start = "2026-11-01T10:00", recurrence = Recurrence.DAILY)
        val ended = timedEvent(
            id = 2,
            start = "2026-11-01T10:00",
            recurrence = Recurrence.DAILY,
            recurrenceUntil = LocalDate.parse("2026-12-04"),
        )
        val excepted = timedEvent(
            id = 3,
            start = "2026-12-05T10:00",
            recurrence = Recurrence.DAILY,
            recurrenceUntil = LocalDate.parse("2026-12-06"),
            exceptions = listOf(LocalDate.parse("2026-12-06")),
        )
        val multiDayOngoing = timedEvent(
            id = 4,
            start = "2026-12-04T10:00",
            durationHours = 48,
            recurrence = Recurrence.WEEKLY,
        )

        val result = futureEventsNeedingReminderUpdate(
            previous,
            updated,
            listOf(ongoing, ended, excepted, multiDayOngoing),
            appDefaultReminderMinutes = 30,
            now = now,
            zone = zone,
        )

        assertEquals(listOf(1L, 4L), result.map { it.id })
        assertTrue(result.all { it.reminders == listOf(5) })
    }

    @Test
    fun supportsClearingNotificationsAndResettingToSettings() {
        val future = timedEvent(id = 1, start = "2026-12-06T10:00", reminders = listOf(30))

        val cleared = futureEventsNeedingReminderUpdate(
            previous = calendar(defaultReminders = null),
            calendar = calendar(defaultReminders = emptyList()),
            events = listOf(future),
            appDefaultReminderMinutes = 30,
            now = now,
            zone = zone,
        )
        assertEquals(listOf(emptyList<Int>()), cleared.map { it.reminders })

        val resetToSettings = futureEventsNeedingReminderUpdate(
            previous = calendar(defaultReminders = emptyList()),
            calendar = calendar(defaultReminders = null),
            events = listOf(future.copy(reminders = emptyList())),
            appDefaultReminderMinutes = 15,
            now = now,
            zone = zone,
        )
        assertEquals(listOf(listOf(15)), resetToSettings.map { it.reminders })
    }

    @Test
    fun skipsUpdatingEventsWhenEffectiveDefaultRemindersDidNotChange() {
        val previous = calendar(defaultReminders = null)
        val renamed = previous.copy(name = "Day job")
        val future = timedEvent(id = 1, start = "2026-12-06T10:00", reminders = listOf(5))

        val result = futureEventsNeedingReminderUpdate(previous, renamed, listOf(future), appDefaultReminderMinutes = 30, now = now, zone = zone)

        assertTrue(result.isEmpty())
    }

    @Test
    fun forceRepairsFutureHighImportanceEventWithOlderReminders() {
        val current = calendar(defaultReminders = listOf(30, 60, 90))
        val event = timedEvent(id = 1, start = "2026-12-06T10:00", reminders = listOf(30))
            .copy(importance = Importance.HIGH)

        val normal = futureEventsNeedingReminderUpdate(
            previous = current,
            calendar = current,
            events = listOf(event),
            appDefaultReminderMinutes = 30,
            now = now,
            zone = zone,
        )
        assertTrue(normal.isEmpty())

        val repaired = futureEventsNeedingReminderUpdate(
            previous = current,
            calendar = current,
            events = listOf(event),
            appDefaultReminderMinutes = 30,
            now = now,
            zone = zone,
            force = true,
        )
        assertEquals(listOf(1L), repaired.map { it.id })
        assertEquals(listOf(30, 60, 90), repaired.single().reminders)
    }
}
