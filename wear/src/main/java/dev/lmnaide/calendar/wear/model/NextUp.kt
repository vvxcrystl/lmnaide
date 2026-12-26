package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.Fmt
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** The events the tile and complication choose from. Tasks have their own. */
fun upcomingEvents(index: EventIndex, today: LocalDate): List<Occurrence> =
    index.occurrences(today, today.plusDays(SCHEDULE_DAYS)).filter { !it.isTask }

/**
 * The event to show at [now]: the earliest one still going or ahead. Within a day, timed events
 * come before all-day ones, so a holiday doesn't hide the next meeting.
 */
fun nextEvent(events: List<Occurrence>, now: LocalDateTime): Occurrence? = events
    .filter { it.end > now }
    .minWithOrNull(
        compareBy<Occurrence> { maxOf(it.startDate, now.toLocalDate()) }
            .thenBy { it.inAllDayLane }
            .thenBy { it.start }
            .thenBy(EventIndex::importanceRank)
            .thenBy { it.end },
    )

/** What to show from [from] until [until]; the last slot has no end. */
data class NextEventSlot(val from: LocalDateTime, val until: LocalDateTime?, val event: Occurrence?)

/**
 * The next events in turn, so a tile moves on when one ends without asking again. Slots also break
 * at midnight, when "Tomorrow" becomes "Today".
 */
fun nextEventSlots(events: List<Occurrence>, now: LocalDateTime, count: Int = 8): List<NextEventSlot> {
    val slots = mutableListOf<NextEventSlot>()
    var from = now
    while (true) {
        val event = nextEvent(events, from)
        val until = event?.let { minOf(it.end, from.toLocalDate().plusDays(1).atStartOfDay()) }
        val last = until == null || slots.size == count - 1
        slots += NextEventSlot(from, if (last) null else until, event)
        if (last) return slots
        from = until
    }
}

/**
 * Timeline slots for the complication over the next [horizon], splitting when an event starts
 * (so a start time flips to "Now"), when it ends, and at midnight. Only includes slots with an
 * event; anything after falls back to the timeline's default data.
 */
fun complicationSlots(
    events: List<Occurrence>,
    now: LocalDateTime,
    horizon: Duration = Duration.ofHours(24),
    maxEntries: Int = 16,
): List<NextEventSlot> {
    val cutoff = now.plus(horizon)
    val slots = mutableListOf<NextEventSlot>()
    var from = now
    while (from < cutoff && slots.size < maxEntries) {
        val event = nextEvent(events, from) ?: break
        val midnight = from.toLocalDate().plusDays(1).atStartOfDay()
        val startFlip = event.start.takeIf { !event.inAllDayLane && from < it }
        val until = listOfNotNull(event.end, startFlip, midnight, cutoff).min()
        slots += NextEventSlot(from, until, event)
        from = until
    }
    return slots
}

/** How far through an event [now] is, from 0 before it starts to 1 when it ends. */
fun progress(event: Occurrence, now: LocalDateTime): Float {
    val length = Duration.between(event.start, event.end).toMillis()
    if (length <= 0 || now <= event.start) return 0f
    return (Duration.between(event.start, now).toMillis().toFloat() / length).coerceIn(0f, 1f)
}

/** Compact label for a small complication: "Now", start time today, "All day", or weekday. */
fun shortWhen(event: Occurrence, now: LocalDateTime, use24h: Boolean): String {
    val today = now.toLocalDate()
    return when {
        event.startDate > today -> event.startDate.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
        event.inAllDayLane -> "All day"
        now >= event.start && now < event.end -> "Now"
        else -> Fmt.time(event.start.toLocalTime(), use24h)
    }
}

/** "9 AM – 10 AM", or "Tomorrow, 9 AM – 10 AM" when it isn't today. */
fun longWhen(event: Occurrence, now: LocalDateTime, use24h: Boolean): String {
    val today = now.toLocalDate()
    val date = maxOf(event.startDate, today)
    val time = timeOnDay(event, date, use24h)
    return if (date == today) time else "${dayName(date, today)}, $time"
}

/** Overdue tasks, then the ones coming up. */
fun nextTasks(index: EventIndex, today: LocalDate, count: Int): List<Occurrence> {
    val tasks = index.tasks(today)
    return (tasks.overdue + tasks.upcoming.flatMap { it.second }).take(count)
}

/** The text of the task complication. [title] is null when there's nothing left to do. */
data class TaskSummary(val short: String, val text: String, val title: String?)

fun taskSummary(index: EventIndex, today: LocalDate, use24h: Boolean): TaskSummary {
    val next = nextTasks(index, today, 1).firstOrNull() ?: return TaskSummary("Done", "All done", null)
    val due = tasksDue(index, today)
    return TaskSummary(
        short = if (due == 0) "Done" else "$due",
        text = next.event.titleOrPlaceholder,
        title = when (due) {
            0 -> taskDue(next, today, use24h)
            1 -> "1 task due"
            else -> "$due tasks due"
        },
    )
}

/** The instance that was opened; for a series that's the tapped one, not the first. */
fun occurrenceOf(event: EventEntity, calendar: CalendarEntity?, instanceId: Long): Occurrence {
    val firstStart = event.localStart()
    val start = if (event.recurrence != Recurrence.NONE && instanceId != 0L) {
        Occurrence.instanceStart(instanceId)
    } else {
        firstStart
    }
    val length = Duration.between(firstStart, maxOf(event.localEnd(), firstStart))
    return Occurrence(event, start, start.plus(length), event.displayColor(calendar?.color ?: 0), calendar?.name.orEmpty())
}
