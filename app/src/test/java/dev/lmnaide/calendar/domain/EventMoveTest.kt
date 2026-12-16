package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class EventMoveTest {
    private val zone = ZoneId.of("America/Toronto")
    private val day = LocalDate.of(2026, 12, 14)

    private fun event(start: LocalDateTime, minutes: Long, recurrence: Recurrence = Recurrence.NONE) = EventEntity(
        id = 7, calendarId = 1, title = "Gym", recurrence = recurrence,
        start = EventEntity.toStored(start, false, zone),
        end = EventEntity.toStored(start.plusMinutes(minutes), false, zone),
    )

    private fun occurrence(event: EventEntity, start: LocalDateTime, minutes: Long) =
        Occurrence(event, start, start.plusMinutes(minutes), 0, "")

    private fun EventEntity.times() = localStart(zone) to localEnd(zone)

    @Test fun movingAnEventKeepsItsLength() {
        val gym = event(day.atTime(9, 0), 90)
        val moved = movedEvent(gym, occurrence(gym, day.atTime(9, 0), 90), day.plusDays(1).atTime(14, 30), null, zone)
        assertEquals(day.plusDays(1).atTime(14, 30) to day.plusDays(1).atTime(16, 0), moved.times())
    }

    @Test fun movingATaskKeepsItDoneOnItsNewDay() {
        val task = event(day.atTime(17, 0), 0).copy(kind = EventKind.TASK, completions = listOf(day.toEpochDay()))
        val moved = movedEvent(task, occurrence(task, day.atTime(17, 0), 0), day.plusDays(1).atTime(18, 0), null, zone)
        assertEquals(day.plusDays(1).atTime(18, 0) to day.plusDays(1).atTime(18, 0), moved.times())
        assertEquals(listOf(day.plusDays(1).toEpochDay()), moved.completions)
    }

    @Test fun scopesOfARepeatingEvent() {
        val series = event(day.atTime(9, 0), 60, Recurrence.DAILY).copy(
            recurrenceUntil = day.plusDays(10).toEpochDay(),
            exceptions = listOf(day.plusDays(1).toEpochDay(), day.plusDays(5).toEpochDay()),
        )
        // Thursday's 9:00 occurrence moves to Friday at 11:00.
        val thursday = occurrence(series, day.plusDays(3).atTime(9, 0), 60)
        val target = day.plusDays(4).atTime(11, 0)

        val one = movedEvent(series, thursday, target, EditScope.THIS, zone)
        assertEquals(target to target.plusHours(1), one.times())
        assertEquals(Recurrence.NONE, one.recurrence)
        assertEquals(emptyList<Long>(), one.exceptions)

        val following = movedEvent(series, thursday, target, EditScope.FOLLOWING, zone)
        assertEquals(target to target.plusHours(1), following.times())
        assertEquals(listOf(day.plusDays(6).toEpochDay()), following.exceptions)
        assertEquals(day.plusDays(11).toEpochDay(), following.recurrenceUntil)

        val all = movedEvent(series, thursday, target, EditScope.ALL, zone)
        assertEquals(day.plusDays(1).atTime(11, 0) to day.plusDays(1).atTime(12, 0), all.times())
        assertEquals(listOf(day.plusDays(2).toEpochDay(), day.plusDays(6).toEpochDay()), all.exceptions)
        assertEquals(Recurrence.DAILY, all.recurrence)
    }
}
