package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.WearSyncState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

val EventEntity.titleOrPlaceholder: String get() = title.ifBlank { "(No title)" }

private fun monthDay(date: LocalDate) = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()).format(date)

/** "Today", "Tomorrow" or "Mon, Dec 28". */
fun dayName(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    else -> Fmt.dayMedium(date, today)
}

/** "Today, Dec 25", "Tomorrow, Dec 26" or "Mon, Dec 28". */
fun dayHeader(date: LocalDate, today: LocalDate): String = when (date) {
    today, today.plusDays(1) -> "${dayName(date, today)}, ${monthDay(date)}"
    else -> dayName(date, today)
}

/** The time shown on an event's card under [date]; a multi-day event says where that day falls in it. */
fun timeOnDay(occurrence: Occurrence, date: LocalDate, use24h: Boolean): String = when {
    occurrence.allDay -> "All day"
    occurrence.startDate == occurrence.lastDate -> Fmt.occurrenceTime(occurrence, use24h)
    date == occurrence.startDate -> "From ${Fmt.time(occurrence.start.toLocalTime(), use24h)}"
    date == occurrence.lastDate -> "Until ${Fmt.time(occurrence.end.toLocalTime(), use24h)}"
    else -> "All day"
}

/** When a task is due, outside a list that already says the day: "9 PM", "Tomorrow, 9 AM", "Overdue, Dec 24". */
fun taskDue(task: Occurrence, today: LocalDate, use24h: Boolean): String {
    val time = if (task.allDay) null else Fmt.time(task.start.toLocalTime(), use24h)
    return when {
        task.startDate < today -> "Overdue, ${monthDay(task.startDate)}"
        task.startDate == today -> time ?: "Today"
        else -> listOfNotNull(dayName(task.startDate, today), time).joinToString(", ")
    }
}

fun pendingTasks(count: Int): String = if (count == 1) "1 pending task" else "$count pending tasks"

fun scopeLabel(scope: EditScope, isTask: Boolean): String = when (scope) {
    EditScope.THIS -> if (isTask) "This task" else "This event"
    EditScope.FOLLOWING -> "This and following"
    EditScope.ALL -> if (isTask) "All tasks" else "All events"
}

/** "Synced just now", "Synced 5m ago" or "Not synced". */
fun lastSynced(syncedAtMillis: Long, nowMillis: Long): String {
    if (syncedAtMillis == 0L) return "Not synced"
    val minutes = (nowMillis - syncedAtMillis) / 60_000
    return when {
        minutes < 1 -> "Synced just now"
        minutes < 60 -> "Synced ${minutes}m ago"
        minutes < 24 * 60 -> "Synced ${minutes / 60}h ago"
        else -> "Synced ${minutes / (24 * 60)}d ago"
    }
}

/** What went wrong with the last sync, or null. */
fun syncProblem(state: WearSyncState): String? = when {
    state.syncing || !state.syncFailed -> null
    state.phoneConnected -> "Couldn't sync"
    else -> "Phone not connected"
}
