package dev.lmnaide.calendar.reminders

import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.RecurrenceExpander
import org.junit.Assert.*
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class ClockAlarmPolicyTest {
    private val zone = ZoneId.of("America/Regina")

    private fun occurrence(
        start: String = "2026-10-16T15:00", allDay: Boolean = false,
        importance: Importance? = Importance.HIGH, task: Boolean = false,
        completed: Boolean = false, reminders: List<Int> = emptyList(),
    ): Occurrence {
        val local = LocalDateTime.parse(start)
        val end = if (allDay) local.plusDays(1) else local.plusHours(1)
        val event = EventEntity(
            id = 1, calendarId = 1, title = "Appointment", start = EventEntity.toStored(local, allDay, zone),
            end = EventEntity.toStored(end, allDay, zone), allDay = allDay, importance = importance,
            kind = if (task) EventKind.TASK else EventKind.EVENT,
            completions = if (completed) listOf(local.toLocalDate().toEpochDay()) else emptyList(), reminders = reminders,
        )
        return Occurrence(event, local, end, 0, "")
    }

    private fun at(local: String, zone: ZoneId = this.zone): Instant = LocalDateTime.parse(local).atZone(zone).toInstant()

    /** The default alarm, 30 min before. */
    private fun alarm(occurrence: Occurrence, zone: ZoneId = this.zone) =
        ClockAlarmPolicy.alarms(occurrence, zone).single { it.minutes == 30 }

    private fun status(occurrence: Occurrence, now: Instant, zone: ZoneId = this.zone) =
        ClockAlarmPolicy.status(alarm(occurrence, zone), now, zone)

    @Test fun todayRequestsThirtyMinutesBeforeStart() {
        assertEquals(ClockAlarmStatus.READY, status(occurrence(), at("2026-10-16T10:00")))
        assertEquals(at("2026-10-16T14:30"), alarm(occurrence()).at.toInstant())
    }

    @Test fun tomorrowIsNotSafeUntilTodaysSameTimeHasPassed() {
        val occurrence = occurrence("2026-10-17T15:00")
        assertEquals(ClockAlarmStatus.TOO_EARLY, status(occurrence, at("2026-10-16T14:29"), zone))
        assertEquals(ClockAlarmStatus.READY, status(occurrence, at("2026-10-16T14:31"), zone))
    }

    @Test fun neverRequestsAWeekAheadAsTodaysAlarm() {
        assertEquals(ClockAlarmStatus.TOO_EARLY,
            status(occurrence("2026-10-23T15:00"), at("2026-10-16T10:00"), zone))
    }

    @Test fun midnightReminderIsOnPreviousDay() {
        val occurrence = occurrence("2026-10-17T00:15")
        assertEquals(ClockAlarmStatus.READY, status(occurrence, at("2026-10-16T20:00")))
        assertEquals(at("2026-10-16T23:45"), alarm(occurrence).at.toInstant())
    }

    @Test fun passedAlarmDoesNotSilentlyRollToTomorrow() {
        for (now in listOf("2026-10-16T14:30", "2026-10-16T14:45", "2026-10-17T09:00")) {
            assertEquals(ClockAlarmStatus.PAST, status(occurrence(), at(now), zone))
        }
    }

    @Test fun allDayUsesEightThirtyInDeviceTimeZone() {
        val occurrence = occurrence("2026-10-17T00:00", allDay = true)
        assertEquals(ClockAlarmStatus.READY, status(occurrence, at("2026-10-16T10:00")))
        assertEquals(at("2026-10-17T08:30"), alarm(occurrence).at.toInstant())
    }

    @Test fun onlyHighImportanceAndUnfinishedItemsGetAlarms() {
        for (importance in listOf(null, Importance.LOW, Importance.MEDIUM)) {
            assertTrue(ClockAlarmPolicy.alarms(occurrence(importance = importance, reminders = listOf(10)), zone).isEmpty())
        }
        assertTrue(ClockAlarmPolicy.alarms(occurrence(task = true, completed = true), zone).isEmpty())
        assertEquals(ClockAlarmStatus.READY, status(occurrence(task = true), at("2026-10-16T10:00")))
    }

    @Test fun everyNotificationTimeGetsItsOwnAlarmADayAhead() {
        // A week-before notification, an hour before, and the 30-minute default.
        val occurrence = occurrence("2026-10-23T15:00", reminders = listOf(7 * 24 * 60, 60))
        val alarms = ClockAlarmPolicy.alarms(occurrence, zone)
        assertEquals(listOf(at("2026-10-16T15:00"), at("2026-10-23T14:00"), at("2026-10-23T14:30")), alarms.map { it.at.toInstant() })
        val now = at("2026-10-16T10:00")
        assertEquals(listOf(ClockAlarmStatus.READY, ClockAlarmStatus.TOO_EARLY, ClockAlarmStatus.TOO_EARLY),
            alarms.map { ClockAlarmPolicy.status(it, now, zone) })
        assertEquals(ClockAlarmStatus.READY, ClockAlarmPolicy.status(alarms[2], at("2026-10-22T14:31"), zone))
    }

    @Test fun highImportanceAddsFallbackEvenWithoutConfiguredRemindersAndDeduplicatesIt() {
        assertEquals(listOf(30), ClockAlarmPolicy.reminderMinutes(occurrence()))
        assertEquals(listOf(10, 30, 60), ClockAlarmPolicy.reminderMinutes(occurrence(reminders = listOf(10, 30, 60, 30))))
        assertEquals(emptyList<Int>(), ClockAlarmPolicy.reminderMinutes(occurrence(importance = Importance.MEDIUM)))
        assertEquals(listOf(15), ClockAlarmPolicy.reminderMinutes(occurrence(importance = Importance.LOW, reminders = listOf(15))))
    }

    @Test fun highImportanceEventWithThreeRemindersSetsAnAlarmForEachTime() {
        val alarms = ClockAlarmPolicy.alarms(
            occurrence("2026-10-16T13:30", reminders = listOf(30, 60, 90)),
            zone,
        )
        assertEquals(
            listOf(at("2026-10-16T12:00"), at("2026-10-16T12:30"), at("2026-10-16T13:00")),
            alarms.map { it.at.toInstant() },
        )
    }

    @Test fun recurringAlarmUsesSelectedOccurrenceAndRespectsExceptions() {
        val base = occurrence().event.copy(recurrence = Recurrence.DAILY, exceptions = listOf(java.time.LocalDate.parse("2026-10-17").toEpochDay()))
        val day = java.time.LocalDate.parse("2026-10-18")
        val next = RecurrenceExpander.expand(base, 0, "", day.minusDays(1), day, zone).single()
        assertEquals(day, next.startDate)
        assertEquals(ClockAlarmStatus.READY, status(next, at("2026-10-18T10:00"), zone))
        assertEquals(at("2026-10-18T14:30"), alarm(next).at.toInstant())
    }

    @Test fun setupWakeupFallsInsideTheSafeDayAcrossDstChanges() {
        val newYork = ZoneId.of("America/New_York")
        for (start in listOf("2026-03-08T09:00", "2026-11-01T09:00", "2026-10-16T15:00")) {
            val occurrence = occurrence(start)
            val setup = ClockAlarmPolicy.setupAt(alarm(occurrence, newYork)).toInstant()
            assertEquals(start, ClockAlarmStatus.READY, status(occurrence, setup, newYork))
            assertEquals(start, ClockAlarmStatus.TOO_EARLY,
                status(occurrence, setup.minusSeconds(120), newYork))
        }
    }

    @Test fun thirtyMinutesMeansElapsedTimeAcrossSpringClockJump() {
        val newYork = ZoneId.of("America/New_York")
        val occurrence = occurrence("2026-03-08T03:10")
        val alarm = alarm(occurrence, newYork).at
        assertEquals("01:40", alarm.toLocalTime().toString())
        assertEquals(Duration.ofMinutes(30), Duration.between(alarm.toInstant(), occurrence.start.atZone(newYork).toInstant()))
        assertEquals(ClockAlarmStatus.READY, status(occurrence, at("2026-03-08T01:00", newYork), newYork))
    }

    @Test fun ambiguousDstWallTimeIsNotSentToAClockThatMayChooseAnotherOffset() {
        val newYork = ZoneId.of("America/New_York")
        assertEquals(ClockAlarmStatus.UNSUPPORTED_TIME,
            status(occurrence("2026-11-01T02:00"), at("2026-11-01T00:00", newYork), newYork))
    }

    @Test fun minutePrecisionNeverSetsAnAlarmAfterItsReminderTime() {
        val occurrence = occurrence("2026-10-16T15:00:45")
        assertEquals(at("2026-10-16T14:30"), alarm(occurrence).at.toInstant())
        assertEquals(ClockAlarmStatus.PAST, status(occurrence, at("2026-10-16T14:30:01"), zone))
    }
}
