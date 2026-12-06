package dev.lmnaide.calendar.reminders

import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.domain.Occurrence
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

enum class ClockAlarmStatus { READY, TOO_EARLY, PAST, UNSUPPORTED_TIME }

/** One Clock alarm: a high-importance occurrence's reminder [minutes] before its anchor time. */
data class ClockAlarm(val occurrence: Occurrence, val minutes: Int, val at: ZonedDateTime)

/**
 * Clock's public intent accepts a time of day, not a date, so an alarm is sent only once its next
 * wall-clock match is the intended day: within 24 hours. Never request the wrong day.
 */
object ClockAlarmPolicy {
    const val MINUTES_BEFORE = 30
    val ALL_DAY_TIME: LocalTime = LocalTime.of(9, 0)

    fun reminderMinutes(occurrence: Occurrence): List<Int> =
        (occurrence.event.reminders + if (occurrence.event.importance == Importance.HIGH) listOf(MINUTES_BEFORE) else emptyList())
            .distinct()

    /** Every notification time on an unfinished high-importance occurrence becomes a Clock alarm. */
    fun alarms(occurrence: Occurrence, zone: ZoneId): List<ClockAlarm> {
        if (occurrence.event.importance != Importance.HIGH || occurrence.completed) return emptyList()
        val anchor = (if (occurrence.allDay) occurrence.start.with(ALL_DAY_TIME) else occurrence.start).atZone(zone)
        return reminderMinutes(occurrence).sorted().reversed().map { minutes ->
            ClockAlarm(occurrence, minutes, anchor.minusMinutes(minutes.toLong()).truncatedTo(ChronoUnit.MINUTES))
        }
    }

    /** One minute after yesterday's same wall time, so the next such time is the intended day. */
    fun setupAt(alarm: ClockAlarm): ZonedDateTime = alarm.at.minusDays(1).plusMinutes(1)

    fun status(alarm: ClockAlarm, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): ClockAlarmStatus {
        val at = alarm.at
        if (!at.toInstant().isAfter(now)) return ClockAlarmStatus.PAST
        // Reject ambiguous wall times too: Clock apps can choose a different overlap offset.
        if (zone.rules.getValidOffsets(at.toLocalDateTime()).size != 1) return ClockAlarmStatus.UNSUPPORTED_TIME
        val today = now.atZone(zone).toLocalDate()
        var next = today.atTime(at.toLocalTime()).atZone(zone)
        if (!next.toInstant().isAfter(now)) next = today.plusDays(1).atTime(at.toLocalTime()).atZone(zone)
        return if (next.toInstant() == at.toInstant()) ClockAlarmStatus.READY else ClockAlarmStatus.TOO_EARLY
    }
}
