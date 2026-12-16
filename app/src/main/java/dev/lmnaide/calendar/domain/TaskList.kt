package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Recurrence
import java.time.LocalDate
import java.time.ZoneId

/**
 * The tasks list: open tasks grouped by due date, overdue ones first, then recently completed ones.
 * A repeating task shows its next open occurrence, plus its latest missed one if it has one, so a
 * daily task doesn't fill the list.
 */
data class TaskList(
    val overdue: List<Occurrence>,
    val upcoming: List<Pair<LocalDate, List<Occurrence>>>,
    val completed: List<Occurrence>,
) {
    companion object {
        /** How far back missed repeats and completed tasks are shown. */
        const val LOOKBACK_DAYS = 30L

        /** How far ahead a repeating task's next occurrence is looked for. */
        private const val LOOKAHEAD_YEARS = 5L

        fun build(
            tasks: List<EventEntity>,
            calendars: Map<Long, CalendarEntity>,
            today: LocalDate,
            zone: ZoneId = ZoneId.systemDefault(),
        ): TaskList {
            val open = mutableListOf<Occurrence>()
            val completed = mutableListOf<Occurrence>()
            val recent = today.minusDays(LOOKBACK_DAYS)
            for (task in tasks) {
                val calendar = calendars[task.calendarId] ?: continue
                val color = task.displayColor(calendar.color)
                fun expand(from: LocalDate, to: LocalDate) =
                    RecurrenceExpander.expand(task, color, calendar.name, from, to, zone)
                fun firstOpen(from: LocalDate, to: LocalDate) =
                    RecurrenceExpander.firstMatching(task, color, calendar.name, from, to, zone) { !it.completed }

                if (task.recurrence == Recurrence.NONE) {
                    val only = expand(LocalDate.MIN, LocalDate.MAX).firstOrNull() ?: continue
                    when {
                        !only.completed -> open += only
                        only.startDate >= recent -> completed += only
                    }
                    continue
                }
                expand(recent, today.minusDays(1)).lastOrNull { !it.completed }?.let { open += it }
                firstOpen(today, today.plusYears(LOOKAHEAD_YEARS))?.let { open += it }
                val lastCompletion = task.completions.maxOrNull()?.let(LocalDate::ofEpochDay)
                if (lastCompletion != null && lastCompletion >= recent) {
                    completed += expand(recent, lastCompletion).filter { it.completed }
                }
            }
            // By day first: the usual order puts all-day items ahead of every timed one, even an earlier day's.
            open.sortWith(compareBy<Occurrence> { it.startDate }.then(EventIndex.OccurrenceOrder))
            val (overdue, ahead) = open.partition { it.startDate < today }
            return TaskList(
                overdue = overdue,
                upcoming = ahead.groupBy { it.startDate }.toList(),
                completed = completed.sortedWith(compareByDescending<Occurrence> { it.start }.thenBy { it.event.title }),
            )
        }
    }
}
