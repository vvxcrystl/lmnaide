package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TaskListTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val zone = ZoneId.systemDefault()
    private val personal = CalendarEntity(id = 1, name = "Personal", color = 0xFF039BE5.toInt())
    private val hidden = CalendarEntity(id = 2, name = "Hidden", color = 0xFF616161.toInt(), visible = false)

    private var nextId = 1L

    private fun task(
        title: String,
        due: LocalDate,
        hour: Int = 9,
        recurrence: Recurrence = Recurrence.NONE,
        completions: List<LocalDate> = emptyList(),
        calendarId: Long = personal.id,
        allDay: Boolean = false,
    ): EventEntity {
        val at = EventEntity.toStored(due.atTime(hour, 0), allDay, zone)
        return EventEntity(
            id = nextId++, calendarId = calendarId, title = title, start = at, end = at, allDay = allDay,
            kind = EventKind.TASK, recurrence = recurrence, completions = completions.map { it.toEpochDay() },
        )
    }

    private fun titles(list: List<Occurrence>) = list.map { it.event.title }

    @Test fun groupsOpenTasksByDueDateAndKeepsRecentCompletedOnes() {
        val events = listOf(
            task("Old bill", today.minusDays(90)),
            task("Call back", today.minusDays(2)),
            task("Laundry", today, hour = 18),
            task("Groceries", today, hour = 8),
            task("Dentist form", today.plusDays(3)),
            task("Done this week", today.minusDays(1), completions = listOf(today.minusDays(1))),
            task("Done long ago", today.minusDays(60), completions = listOf(today.minusDays(60))),
            task("Hidden calendar", today, calendarId = hidden.id),
            EventEntity(id = 99, calendarId = personal.id, title = "Not a task", start = 0, end = 0),
        )
        // The Tasks toggle hides tasks from the calendar views, not from the tasks list.
        val list = EventIndex(events, listOf(personal, hidden), showTasks = false).tasks(today)

        assertEquals(listOf("Old bill", "Call back"), titles(list.overdue))
        assertEquals(listOf(today, today.plusDays(3)), list.upcoming.map { it.first })
        assertEquals(listOf("Groceries", "Laundry"), titles(list.upcoming[0].second))
        assertEquals(listOf("Done this week"), titles(list.completed))
    }

    @Test fun sortsByDueDateBeforePuttingAllDayTasksFirst() {
        val tasks = listOf(task("Tomorrow all day", today.plusDays(1), allDay = true), task("Today timed", today))
        val list = TaskList.build(tasks, mapOf(personal.id to personal), today, zone)

        assertEquals(listOf(today, today.plusDays(1)), list.upcoming.map { it.first })
    }

    @Test fun repeatingTaskShowsLatestMissedAndNextOpenOccurrence() {
        val daily = task(
            "Water plants", today.minusDays(10), recurrence = Recurrence.DAILY,
            completions = listOf(today.minusDays(3), today),
        )
        val list = TaskList.build(listOf(daily), mapOf(personal.id to personal), today, zone)

        assertEquals(listOf(today.minusDays(1)), list.overdue.map { it.startDate })
        // Today's is done, so the next one due is tomorrow's.
        assertEquals(listOf(today.plusDays(1)), list.upcoming.map { it.first })
        assertEquals(listOf(today, today.minusDays(3)), list.completed.map { it.startDate })
        assertTrue(list.completed.all { it.completed })
    }
}
