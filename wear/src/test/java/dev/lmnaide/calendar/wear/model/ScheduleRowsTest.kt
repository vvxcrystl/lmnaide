package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ScheduleRowsTest {
    @get:Rule
    val usLocale = UsLocaleRule()

    private fun List<ScheduleRow>.describe() = map {
        when (it) {
            is ScheduleRow.Month -> "# ${it.month}"
            is ScheduleRow.Day -> dayHeader(it.date, Today)
            is ScheduleRow.Event -> it.occurrence.event.title
            is ScheduleRow.HighTask -> "! ${it.task.event.title}"
            is ScheduleRow.PendingTasks -> pendingTasks(it.count)
            ScheduleRow.NothingToday -> "nothing"
            ScheduleRow.Now -> "now"
        }
    }

    @Test
    fun `now line follows started and all-day events, and empty days are skipped`() {
        val index = indexOf(
            allDay("Holiday", Today),
            event("Breakfast", at(8), at(9)),
            event("Dinner", at(18), at(20)),
            event("Trip", at(9, day = Today.plusDays(3)), at(10, day = Today.plusDays(3))),
        )
        assertEquals(
            listOf("# 2026-12", "Today, Dec 25", "Holiday", "Breakfast", "now", "Dinner", "Mon, Dec 28", "Trip"),
            scheduleRows(index, at(12), showTasks = true).describe(),
        )
    }

    @Test
    fun `high tasks stand alone, the rest fold together, and overdue ones count toward today`() {
        val index = indexOf(
            task("Rent", Today.minusDays(2), Importance.HIGH),
            task("Email", Today.minusDays(1)),
            task("Laundry"),
            task("Done already", done = true),
            task("Pack", Today.plusDays(1)),
        )
        assertEquals(
            listOf("# 2026-12", "Today, Dec 25", "! Rent", "2 pending tasks", "now", "Tomorrow, Dec 26", "1 pending task"),
            scheduleRows(index, at(12), showTasks = true).describe(),
        )
    }

    @Test
    fun `a daily task shows once instead of on every day`() {
        val rows = scheduleRows(indexOf(task("Water plants", recurrence = Recurrence.DAILY)), at(12), showTasks = true)
        assertEquals(listOf("# 2026-12", "Today, Dec 25", "1 pending task", "now"), rows.describe())
    }

    @Test
    fun `hiding tasks hides overdue ones too`() {
        val index = indexOf(task("Email", Today.minusDays(1)), task("Laundry"), showTasks = false)
        assertTrue(scheduleRows(index, at(12), showTasks = false).isEmpty())
    }

    @Test
    fun `today stays in the list when only later days have events`() {
        val tomorrow = Today.plusDays(1)
        val rows = scheduleRows(indexOf(event("Brunch", at(11, day = tomorrow), at(12, day = tomorrow))), at(12), true)
        assertEquals(listOf("# 2026-12", "Today, Dec 25", "nothing", "now", "Tomorrow, Dec 26", "Brunch"), rows.describe())
    }

    @Test
    fun `each month with something in it starts with one banner`() {
        val newYear = Today.plusDays(7)
        val rows = scheduleRows(
            indexOf(allDay("Boxing Day", Today.plusDays(1)), allDay("New Year", newYear), allDay("Return", newYear.plusDays(1))),
            at(12),
            showTasks = true,
        )
        assertEquals(
            listOf(
                "# 2026-12", "Today, Dec 25", "nothing", "now", "Tomorrow, Dec 26", "Boxing Day",
                "# 2027-01", "Fri, Jan 1, 2027", "New Year", "Sat, Jan 2, 2027", "Return",
            ),
            rows.describe(),
        )
    }

    @Test
    fun `rows of a multi-day event have their own keys`() {
        val rows = scheduleRows(indexOf(event("Camp", at(15), at(11, day = Today.plusDays(2)))), at(12), true)
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        assertEquals(
            listOf("From 3 PM", "All day", "Until 11 AM"),
            rows.filterIsInstance<ScheduleRow.Event>().map { timeOnDay(it.occurrence, it.date, use24h = false) },
        )
    }
}
