package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Importance
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class EventOrderTest {
    private val day = LocalDate.of(2026, 10, 12)

    private fun event(title: String, start: LocalDateTime, end: LocalDateTime, importance: Importance? = null) =
        EventEntity(
            calendarId = 1, title = title, importance = importance,
            start = EventEntity.toStored(start, false), end = EventEntity.toStored(end, false),
        )

    private fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0)

    @Test fun ordersEachDayByImportanceAndKeepsTimeOrderWithinALevel() {
        val index = EventIndex(
            listOf(
                event("none 8", at(day, 8), at(day, 9)),
                event("low 9", at(day, 9), at(day, 10), Importance.LOW),
                event("high 15", at(day, 15), at(day, 16), Importance.HIGH),
                event("medium 10", at(day, 10), at(day, 11), Importance.MEDIUM),
                event("high 11", at(day, 11), at(day, 12), Importance.HIGH),
                // Started the day before, so it's carried into this day's list.
                event("low trip", at(day.minusDays(1), 20), at(day, 13), Importance.LOW),
                event("next day none", at(day.plusDays(1), 7), at(day.plusDays(1), 8)),
            ),
            listOf(CalendarEntity(id = 1, name = "Personal", color = 0)),
        )

        val byDay = index.byDay(day.minusDays(1), day.plusDays(1))

        assertEquals(
            listOf("high 11", "high 15", "medium 10", "low trip", "low 9", "none 8"),
            byDay.getValue(day).map { it.event.title },
        )
        assertEquals(
            listOf(day.minusDays(1), day, day.plusDays(1)),
            index.occurrences(day.minusDays(1), day.plusDays(1)).map { it.startDate }.distinct(),
        )
    }
}
