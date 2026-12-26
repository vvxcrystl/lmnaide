package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.wear.WearSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelsTest {
    private val now = 1_800_000_000_000L

    @Test
    fun `sync age rounds down to the largest unit`() {
        fun age(minutes: Long) = lastSynced(now - minutes * 60_000, now)
        assertEquals("Not synced", lastSynced(0L, now))
        assertEquals("Synced just now", age(0))
        assertEquals("Synced 5m ago", age(5))
        assertEquals("Synced 1h ago", age(119))
        assertEquals("Synced 2d ago", age(2 * 24 * 60))
        // The phone's clock can run ahead of the watch's.
        assertEquals("Synced just now", age(-3))
    }

    @Test
    fun `sync problems use plain words`() {
        val failed = WearSyncState(syncFailed = true, phoneConnected = false)
        assertEquals("Phone not connected", syncProblem(failed))
        assertEquals("Couldn't sync", syncProblem(failed.copy(phoneConnected = true)))
        assertNull(syncProblem(failed.copy(syncing = true)))
        assertNull(syncProblem(WearSyncState()))
    }

    @Test
    fun `untitled items get a placeholder`() {
        assertEquals("(No title)", task(" ").titleOrPlaceholder)
    }
}
