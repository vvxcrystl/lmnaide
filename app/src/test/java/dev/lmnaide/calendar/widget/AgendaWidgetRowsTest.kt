package dev.lmnaide.calendar.widget

import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.domain.Occurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AgendaWidgetRowsTest {
    private val today = LocalDate.of(2026, 12, 16)

    private fun item(
        id: Long,
        date: LocalDate,
        kind: EventKind,
        importance: Importance? = null,
        hour: Int = 9,
        allDay: Boolean = false,
    ): Occurrence {
        val event = EventEntity(
            id = id,
            calendarId = 1,
            title = "Item $id",
            start = 0,
            end = 0,
            allDay = allDay,
            kind = kind,
            importance = importance,
        )
        return Occurrence(event, date.atTime(hour, 0), date.atTime(hour + 1, 0), 0, "")
    }

    @Test fun emptyTodayStillShowsAtTopBeforeUpcomingEvents() {
        val tomorrow = today.plusDays(1)
        val rows = buildAgendaRows(listOf(item(1, tomorrow, EventKind.EVENT)), today)
        assertEquals(2, rows.size)
        assertEquals(AgendaRow.EmptyToday(today), rows[0])
        assertTrue(rows[1] is AgendaRow.Event && rows[1].date == tomorrow && rows[1].showDate)
    }

    @Test fun highTasksGetIndividualSlicesAndOtherTasksCollapseIntoPendingRow() {
        val items = listOf(
            item(1, today, EventKind.TASK, Importance.HIGH, hour = 17),
            item(2, today, EventKind.TASK, Importance.MEDIUM, allDay = true),
            item(3, today, EventKind.TASK, null, allDay = true),
            item(4, today, EventKind.EVENT, null, hour = 10),
        )
        val rows = buildAgendaRows(items, today)
        assertEquals(3, rows.size)
        val high = rows[0] as AgendaRow.HighTask
        assertEquals(1L, high.occurrence.event.id)
        assertTrue(high.showDate)
        val pending = rows[1] as AgendaRow.PendingTasks
        assertEquals(2, pending.count)
        assertEquals(false, pending.showDate)
        val event = rows[2] as AgendaRow.Event
        assertEquals(4L, event.occurrence.event.id)
        assertEquals(false, event.showDate)
    }
}
