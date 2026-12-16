package dev.lmnaide.calendar.ui.main

import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.domain.Occurrence
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class EventOrderLayoutTest {
    private val day = LocalDate.of(2026, 10, 12)

    private fun occurrence(id: Int, startHour: Int, endHour: Int, importance: Importance? = null): Occurrence {
        val event = EventEntity(id = id.toLong(), calendarId = 1, title = "$id", start = 0, end = 0, importance = importance)
        return Occurrence(event, day.atTime(startHour, 0), day.atTime(endHour, 0), 0, "")
    }

    @Test fun moreImportantEventTakesTheLeftColumnWhenStartsTie() {
        val placed = layoutDay(listOf(occurrence(1, 9, 12), occurrence(2, 9, 10, Importance.HIGH)), day)
        assertEquals(listOf(2L to 0, 1L to 1), placed.map { it.occurrence.event.id to it.column })
    }

    @Test fun moreImportantItemTakesTheTopLaneOnItsStartDay() {
        val lanes = assignLanes(listOf(occurrence(1, 9, 10), occurrence(2, 15, 16, Importance.MEDIUM)), day, 7)
        assertEquals(listOf(2L to 0, 1L to 1), lanes.map { it.occurrence.event.id to it.lane })
    }

    @Test fun nowLineAlwaysShowsAfterLastStartedOrUntimedItem() {
        val now = day.atTime(12, 0)
        assertEquals(1, nowLineIndex(listOf(occurrence(1, 9, 10), occurrence(2, 15, 16)), now))
        assertEquals(2, nowLineIndex(listOf(occurrence(1, 9, 10), occurrence(2, 10, 11)), now))
        // High at 15:00 sorts above a past 9:00 event; the line still sits below the past event.
        assertEquals(2, nowLineIndex(listOf(occurrence(2, 15, 16, Importance.HIGH), occurrence(1, 9, 10)), now))
        assertEquals(0, nowLineIndex(listOf(occurrence(1, 15, 16)), now))
    }
}
