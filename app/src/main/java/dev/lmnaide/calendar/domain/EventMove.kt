package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Recurrence
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The event to write when [occurrence] is dragged to [start], keeping its length.
 *
 * [scope] is null for an event that doesn't repeat. [EditScope.THIS] returns a standalone copy of
 * the occurrence, [EditScope.FOLLOWING] the new tail of the series, and [EditScope.ALL] the whole
 * series moved by the same amount. Skipped and completed days move with the series.
 */
fun movedEvent(
    series: EventEntity,
    occurrence: Occurrence,
    start: LocalDateTime,
    scope: EditScope?,
    zone: ZoneId = ZoneId.systemDefault(),
): EventEntity {
    val days = ChronoUnit.DAYS.between(occurrence.startDate, start.toLocalDate())
    fun List<Long>.shifted() = map { it + days }
    fun EventEntity.at(newStart: LocalDateTime, length: Duration) = copy(
        start = EventEntity.toStored(newStart, allDay, zone),
        end = EventEntity.toStored(newStart.plus(length), allDay, zone),
    )
    val length = Duration.between(occurrence.start, occurrence.end)
    return when (scope) {
        EditScope.THIS -> series.at(start, length).copy(
            recurrence = Recurrence.NONE,
            recurrenceUntil = null,
            exceptions = emptyList(),
            completions = if (occurrence.completed) listOf(start.toLocalDate().toEpochDay()) else emptyList(),
        )
        EditScope.FOLLOWING -> series.at(start, length).copy(
            recurrenceUntil = series.recurrenceUntil?.plus(days),
            exceptions = series.exceptions.filter { it >= occurrence.startDate.toEpochDay() }.shifted(),
            completions = series.completions.filter { it >= occurrence.startDate.toEpochDay() }.shifted(),
        )
        null, EditScope.ALL -> {
            val seriesStart = series.localStart(zone)
            val seriesLength = Duration.between(seriesStart, maxOf(series.localEnd(zone), seriesStart))
            series.at(seriesStart.plus(Duration.between(occurrence.start, start)), seriesLength).copy(
                recurrenceUntil = series.recurrenceUntil?.plus(days),
                exceptions = series.exceptions.shifted(),
                completions = series.completions.shifted(),
            )
        }
    }
}
