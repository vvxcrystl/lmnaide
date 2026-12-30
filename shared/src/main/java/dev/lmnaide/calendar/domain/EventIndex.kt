package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Importance
import java.time.LocalDate

sealed interface TaskListFilter {
    data object All : TaskListFilter
    data object Default : TaskListFilter
    data class Custom(val listId: Long) : TaskListFilter
}

/** Expands the visible events into occurrences for any date range. */
class EventIndex(
    events: List<EventEntity>,
    calendars: List<CalendarEntity>,
    showTasks: Boolean = true,
) {
    private val calendarsById = calendars.associateBy { it.id }
    private val visibleEvents = events.filter {
        calendarsById[it.calendarId]?.visible == true && (showTasks || !it.isTask)
    }

    // The tasks list ignores the Tasks toggle, which only hides tasks from the calendar views.
    private val visibleTasks = events.filter { it.isTask && calendarsById[it.calendarId]?.visible == true }

    fun tasks(today: LocalDate, filter: TaskListFilter = TaskListFilter.All): TaskList {
        val filtered = when (filter) {
            TaskListFilter.All -> visibleTasks
            TaskListFilter.Default -> visibleTasks.filter { it.taskListId == null }
            is TaskListFilter.Custom -> visibleTasks.filter { it.taskListId == filter.listId }
        }
        return TaskList.build(filtered, calendarsById, today)
    }

    fun occurrences(from: LocalDate, to: LocalDate): List<Occurrence> =
        visibleEvents
            .flatMap { event ->
                val calendar = calendarsById.getValue(event.calendarId)
                RecurrenceExpander.expand(event, event.displayColor(calendar.color), calendar.name, from, to)
            }
            .sortedWith(compareBy<Occurrence> { it.startDate }.then(OccurrenceOrder))

    fun byDay(from: LocalDate, to: LocalDate): Map<LocalDate, List<Occurrence>> {
        val days = HashMap<LocalDate, MutableList<Occurrence>>()
        for (occurrence in occurrences(from, to)) {
            var day = maxOf(occurrence.startDate, from)
            val last = minOf(occurrence.lastDate, to)
            while (day <= last) {
                days.getOrPut(day) { mutableListOf() } += occurrence
                day = day.plusDays(1)
            }
        }
        // Items carried over from earlier days take their place by importance too.
        days.values.forEach { it.sortWith(OccurrenceOrder) }
        return days
    }

    fun search(query: String): List<EventEntity> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return visibleEvents.filter {
            it.title.contains(needle, ignoreCase = true) ||
                it.location.contains(needle, ignoreCase = true) ||
                it.description.contains(needle, ignoreCase = true)
        }
    }

    fun calendarOf(event: EventEntity): CalendarEntity? = calendarsById[event.calendarId]

    /** The next occurrence from [today] for a series, or the first one if none are upcoming. */
    fun representative(event: EventEntity, today: LocalDate): Occurrence? {
        val calendar = calendarsById[event.calendarId] ?: return null
        val color = event.displayColor(calendar.color)
        val first = event.localStart().toLocalDate()
        return RecurrenceExpander.first(event, color, calendar.name, today, today.plusYears(5))
            ?: RecurrenceExpander.first(event, color, calendar.name, first, first.plusDays(1))
    }

    companion object {
        val Empty = EventIndex(emptyList(), emptyList())

        /** High, Medium, Low, then no importance. */
        fun importanceRank(occurrence: Occurrence): Int = when (occurrence.event.importance) {
            Importance.HIGH -> 0
            Importance.MEDIUM -> 1
            Importance.LOW -> 2
            null -> 3
        }

        /**
         * The order of items within one day: by importance, then all-day and multi-day first, then
         * by start, then longer first.
         */
        val OccurrenceOrder: Comparator<Occurrence> =
            compareBy<Occurrence>(::importanceRank)
                .thenBy { !it.inAllDayLane }
                .thenBy { it.start }
                .thenByDescending { it.end }
                .thenBy { it.event.title }
    }
}
