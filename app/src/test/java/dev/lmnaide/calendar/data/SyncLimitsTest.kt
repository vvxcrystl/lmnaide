package dev.lmnaide.calendar.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SyncLimitsTest {
    @Test
    fun dateBoundsAcceptEndpointsAndRejectOutOfRange() {
        assertTrue(SyncLimits.validDate(LocalDate.of(1900, 1, 1)))
        assertTrue(SyncLimits.validDate(LocalDate.of(2200, 12, 31)))
        assertFalse(SyncLimits.validDate(LocalDate.of(1899, 12, 31)))
        assertFalse(SyncLimits.validDate(LocalDate.of(2201, 1, 1)))
    }
}
