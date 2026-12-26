package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.data.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class NextUpTest {
    @get:Rule
    val usLocale = UsLocaleRule()

    private val tomorrow = Today.plusDays(1)

    @Test
    fun `an all-day event waits behind today's timed events but beats tomorrow's`() {
        val events = upcomingEvents(
            indexOf(
                allDay("Holiday", Today),
                event("Dinner", at(18), at(20)),
                event("Brunch", at(11, day = tomorrow), at(12, day = tomorrow)),
                task("Laundry"),
            ),
            Today,
        )
        assertEquals("Dinner", nextEvent(events, at(12))?.event?.title)
        assertEquals("Dinner", nextEvent(events, at(19))?.event?.title)
        assertEquals("Holiday", nextEvent(events, at(20))?.event?.title)
        assertEquals("Brunch", nextEvent(events, at(0, day = tomorrow))?.event?.title)
        assertNull(nextEvent(events, at(12, day = tomorrow)))
    }

    @Test
    fun `slots run on from each other and break at midnight`() {
        val events = upcomingEvents(
            indexOf(event("Dinner", at(18), at(20)), event("Brunch", at(11, day = tomorrow), at(12, day = tomorrow))),
            Today,
        )
        val midnight = tomorrow.atStartOfDay()
        assertEquals(
            listOf(
                Triple(at(12), at(20), "Dinner"),
                Triple(at(20), midnight, "Brunch"),
                Triple(midnight, at(12, day = tomorrow), "Brunch"),
                Triple(at(12, day = tomorrow), null, null),
            ),
            nextEventSlots(events, at(12)).map { Triple(it.from, it.until, it.event?.event?.title) },
        )
        assertNull(nextEventSlots(events, at(12), count = 2).last().until)
    }

    @Test
    fun `progress runs from the start to the end`() {
        val dinner = upcomingEvents(indexOf(event("Dinner", at(18), at(20))), Today).single()
        assertEquals(0f, progress(dinner, at(12)), 0f)
        assertEquals(0.25f, progress(dinner, at(18, 30)), 0.001f)
        assertEquals(1f, progress(dinner, at(21)), 0f)
    }

    @Test
    fun `complication times format compactly, show Now while ongoing, and name future days`() {
        val (holiday, dinner, late, brunch) = upcomingEvents(
            indexOf(
                allDay("Holiday", Today),
                event("Dinner", at(18), at(20)),
                event("Late", at(20, 30), at(21)),
                event("Brunch", at(11, day = tomorrow), at(12, day = tomorrow)),
            ),
            Today,
        )
        assertEquals("6 PM", shortWhen(dinner, at(12), use24h = false))
        assertEquals("18:00", shortWhen(dinner, at(12), use24h = true))
        assertEquals("Now", shortWhen(dinner, at(18, 30), use24h = false))
        assertEquals("8:30 PM", shortWhen(late, at(12), use24h = false))
        assertEquals("All day", shortWhen(holiday, at(12), use24h = false))
        assertEquals("6 PM – 8 PM", longWhen(dinner, at(12), use24h = false))
        assertEquals("Sat", shortWhen(brunch, at(12), use24h = false))
        assertEquals("Tomorrow, 11 AM – 12 PM", longWhen(brunch, at(12), use24h = false))
    }

    @Test
    fun `complication slots split at start, end, midnight and the 24h cutoff`() {
        val events = upcomingEvents(
            indexOf(
                event("Dinner", at(18), at(20)),
                event("Brunch", at(11, day = tomorrow), at(12, day = tomorrow)),
            ),
            Today,
        )
        val midnight = tomorrow.atStartOfDay()
        val slots = complicationSlots(events, at(12))
        assertEquals(
            listOf(
                Triple(at(12), at(18), "6 PM"),
                Triple(at(18), at(20), "Now"),
                Triple(at(20), midnight, "Sat"),
                Triple(midnight, at(11, day = tomorrow), "11 AM"),
                Triple(at(11, day = tomorrow), at(12, day = tomorrow), "Now"),
            ),
            slots.map { Triple(it.from, it.until, shortWhen(it.event!!, it.from, use24h = false)) },
        )
        assertEquals(emptyList<NextEventSlot>(), complicationSlots(emptyList(), at(12)))
    }

    @Test
    fun `next tasks start with overdue ones and skip completed ones`() {
        val index = indexOf(
            task("Pack", tomorrow),
            task("Laundry"),
            task("Email", Today.minusDays(1)),
            task("Done already", done = true),
        )
        val tasks = nextTasks(index, Today, 3)
        assertEquals(listOf("Email", "Laundry", "Pack"), tasks.map { it.event.title })
        assertEquals(listOf("Overdue, Dec 24", "Today", "Tomorrow"), tasks.map { taskDue(it, Today, false) })
    }

    @Test
    fun `task summary counts what's due, then falls back to the next task, then to all done`() {
        assertEquals(
            TaskSummary("2", "Email", "2 tasks due"),
            taskSummary(indexOf(task("Email", Today.minusDays(1)), task("Laundry")), Today, false),
        )
        assertEquals(TaskSummary("Done", "Pack", "Tomorrow"), taskSummary(indexOf(task("Pack", tomorrow)), Today, false))
        assertEquals(TaskSummary("Done", "All done", null), taskSummary(indexOf(), Today, false))
    }

    @Test
    fun `opening an instance of a series shows that instance`() {
        val series = task("Water plants", recurrence = Recurrence.DAILY)
        val opened = indexOf(series).occurrences(Today, tomorrow).last()
        assertEquals(opened, occurrenceOf(series, TestCalendar, opened.instanceId))
    }
}
