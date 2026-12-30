package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.data.SyncLimits
import dev.lmnaide.calendar.reminders.ClockAlarmPolicy
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Returns the future events in [calendar] whose reminders should change when [previous]'s default
 * notifications change. Tasks keep their own due-time reminders, and past events are left alone.
 */
internal fun futureEventsNeedingReminderUpdate(
    previous: CalendarEntity,
    calendar: CalendarEntity,
    events: List<EventEntity>,
    appDefaultReminderMinutes: Int?,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    force: Boolean = false,
): List<EventEntity> {
    val oldReminders = previous.newEventReminders(appDefaultReminderMinutes).distinct().sorted()
    val newReminders = calendar.newEventReminders(appDefaultReminderMinutes).distinct().sorted()
    if (!force && oldReminders == newReminders) return emptyList()
    return events
        .asSequence()
        .filter { it.calendarId == calendar.id && !it.isTask }
        .filter { it.reminders.distinct().sorted() != newReminders }
        .filter { hasFutureOccurrence(it, now, zone) }
        .map { it.copy(reminders = newReminders) }
        .toList()
}

internal fun hasFutureOccurrence(
    event: EventEntity,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
): Boolean {
    if (event.recurrence == Recurrence.NONE) {
        return anchorInstant(event.localStart(zone), event.allDay, zone).isAfter(now)
    }
    val today = now.atZone(zone).toLocalDate()
    val until = event.recurrenceUntil?.let(LocalDate::ofEpochDay)
    if (until != null && until < today) return false
    val limit = until ?: SyncLimits.MAX_DATE
    return RecurrenceExpander.firstMatching(event, 0, "", today, limit, zone) {
        anchorInstant(it.start, event.allDay, zone).isAfter(now)
    } != null
}

private fun anchorInstant(start: LocalDateTime, allDay: Boolean, zone: ZoneId): Instant {
    val anchor = if (allDay) start.with(ClockAlarmPolicy.ALL_DAY_TIME) else start
    return anchor.atZone(zone).toInstant()
}
