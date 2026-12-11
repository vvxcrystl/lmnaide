package dev.lmnaide.calendar.ui.event

import dev.lmnaide.calendar.reminders.ClockAlarmStatus
import dev.lmnaide.calendar.reminders.ClockBatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClockAlarmMessageTest {
    @Test
    fun savingNonHighItemStaysSilentEvenWhenAnUnrelatedAlarmWasSent() {
        assertNull(
            clockAlarmMessage(
                batch = ClockBatch(sent = 1, waiting = 0),
                statuses = emptyList(),
                edited = false,
                manual = false,
            ),
        )
    }

    @Test
    fun manualTapReportsWhenWaitingForPreviousClockGap() {
        assertEquals(
            "Clock is still finishing the previous alarm. Try again in a moment.",
            clockAlarmMessage(
                batch = ClockBatch(sent = 0, waiting = 1),
                statuses = listOf(ClockAlarmStatus.READY),
                edited = false,
                manual = true,
            ),
        )
    }

    @Test
    fun savingHighItemReportsAddedAndEditWarning() {
        assertEquals(
            "Adding 2 alarms to Clock. Delete any older alarms for this event in Clock.",
            clockAlarmMessage(
                batch = ClockBatch(sent = 1, waiting = 1),
                statuses = listOf(ClockAlarmStatus.READY, ClockAlarmStatus.READY),
                edited = true,
                manual = false,
            ),
        )
    }
}
