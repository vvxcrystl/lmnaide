package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** How many days after today Schedule, the tiles and the complications look ahead. */
const val SCHEDULE_DAYS = 30L

sealed interface ScheduleRow {
    val key: String

    data class Month(val month: YearMonth) : ScheduleRow {
        override val key = "month $month"
    }

    data class Day(val date: LocalDate) : ScheduleRow {
        override val key = "day $date"
    }

    data class Event(val occurrence: Occurrence, val date: LocalDate) : ScheduleRow {
        override val key = "event $date ${occurrence.key}"
    }

    /** An open High-importance task, shown on its own. */
    data class HighTask(val task: Occurrence) : ScheduleRow {
        override val key = "task ${task.key}"
    }

    /** A day's other open tasks, folded into one row. */
    data class PendingTasks(val date: LocalDate, val count: Int) : ScheduleRow {
        override val key = "pending $date"
    }

    data object NothingToday : ScheduleRow {
        override val key = "nothing"
    }

    data object Now : ScheduleRow {
        override val key = "now"
    }
}

/**
 * Today and every later day with something in it. Overdue tasks count toward today, because the
 * list doesn't show the past. A repeating task shows once, when it's next due, so a daily one
 * doesn't fill all 30 days. Each month starts with its banner. Empty when nothing is planned at all.
 */
fun scheduleRows(index: EventIndex, now: LocalDateTime, showTasks: Boolean): List<ScheduleRow> {
    val today = now.toLocalDate()
    val end = today.plusDays(SCHEDULE_DAYS)
    val eventsByDay = index.byDay(today, end).mapValues { (_, items) -> items.filter { !it.isTask } }
    val tasks = index.tasks(today).takeIf { showTasks }
    val tasksByDay = tasks?.upcoming.orEmpty().toMap()

    var month: YearMonth? = null
    val rows = buildList {
        for (date in generateSequence(today) { it.plusDays(1) }.takeWhile { it <= end }) {
            val isToday = date == today
            val events = eventsByDay[date].orEmpty()
            val openTasks = (if (isToday) tasks?.overdue.orEmpty() else emptyList()) + tasksByDay[date].orEmpty()
            if (!isToday && events.isEmpty() && openTasks.isEmpty()) continue

            if (YearMonth.from(date) != month) {
                month = YearMonth.from(date)
                add(ScheduleRow.Month(YearMonth.from(date)))
            }
            add(ScheduleRow.Day(date))
            val (high, other) = openTasks.partition { it.event.importance == Importance.HIGH }
            high.forEach { add(ScheduleRow.HighTask(it)) }
            if (other.isNotEmpty()) add(ScheduleRow.PendingTasks(date, other.size))
            if (events.isEmpty() && openTasks.isEmpty()) add(ScheduleRow.NothingToday)

            val nowAt = if (isToday) nowLineIndex(events, now) else -1
            events.forEachIndexed { i, event ->
                if (i == nowAt) add(ScheduleRow.Now)
                add(ScheduleRow.Event(event, date))
            }
            if (nowAt == events.size) add(ScheduleRow.Now)
        }
    }
    val nothingPlanned = rows.none { it is ScheduleRow.Event || it is ScheduleRow.HighTask || it is ScheduleRow.PendingTasks }
    return if (nothingPlanned) emptyList() else rows
}

/** After the last untimed or already started event, as in the phone's Schedule. */
fun nowLineIndex(events: List<Occurrence>, now: LocalDateTime): Int =
    events.indexOfLast { it.allDay || it.start <= now } + 1

/** How many tasks are overdue or due today. */
fun tasksDue(index: EventIndex, today: LocalDate): Int {
    val tasks = index.tasks(today)
    return tasks.overdue.size + tasks.upcoming.firstOrNull { it.first == today }?.second.orEmpty().size
}
