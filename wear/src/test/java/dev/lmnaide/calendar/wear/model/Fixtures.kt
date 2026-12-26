package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EventIndex
import org.junit.rules.ExternalResource
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

/** Friday, December 25, 2026. */
val Today: LocalDate = LocalDate.of(2026, 12, 25)

val TestCalendar = CalendarEntity(id = 1, name = "Work", color = 0xFF3F51B5.toInt())

fun at(hour: Int, minute: Int = 0, day: LocalDate = Today): LocalDateTime = day.atTime(LocalTime.of(hour, minute))

private var nextId = 1L

fun event(title: String, start: LocalDateTime, end: LocalDateTime, importance: Importance? = null) = EventEntity(
    id = nextId++,
    calendarId = 1,
    title = title,
    start = EventEntity.toStored(start, allDay = false),
    end = EventEntity.toStored(end, allDay = false),
    importance = importance,
)

fun allDay(title: String, date: LocalDate) = EventEntity(
    id = nextId++,
    calendarId = 1,
    title = title,
    start = EventEntity.toStored(date.atStartOfDay(), allDay = true),
    end = EventEntity.toStored(date.plusDays(1).atStartOfDay(), allDay = true),
    allDay = true,
)

fun task(
    title: String,
    date: LocalDate = Today,
    importance: Importance? = null,
    done: Boolean = false,
    recurrence: Recurrence = Recurrence.NONE,
) = allDay(title, date).copy(
    kind = EventKind.TASK,
    importance = importance,
    recurrence = recurrence,
    completions = if (done) listOf(date.toEpochDay()) else emptyList(),
)

fun indexOf(vararg events: EventEntity, showTasks: Boolean = true) =
    EventIndex(events.toList(), listOf(TestCalendar), showTasks)

/** The expected text is in US English, whatever the machine running the tests uses. */
class UsLocaleRule : ExternalResource() {
    private val original = Locale.getDefault()

    override fun before() = Locale.setDefault(Locale.US)

    override fun after() = Locale.setDefault(original)
}
