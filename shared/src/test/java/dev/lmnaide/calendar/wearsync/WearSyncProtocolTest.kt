package dev.lmnaide.calendar.wearsync

import dev.lmnaide.calendar.contacts.EventPerson
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EditScope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

class WearSyncProtocolTest {
    private val calendars = listOf(
        CalendarEntity(
            id = 7L,
            name = "Work",
            color = 0xFF123456.toInt(),
            visible = false,
            publicDetails = true,
            keywords = "shift, work",
            defaultImportance = Importance.HIGH,
            defaultReminders = listOf(10, 30),
        ),
        CalendarEntity(
            id = 9L,
            name = "Personal",
            color = 0xFF039BE5.toInt(),
            defaultReminders = emptyList(),
        ),
    )

    private val events = listOf(
        EventEntity(
            id = 42L,
            calendarId = 7L,
            title = "Standup",
            description = "Daily catch-up",
            location = "Room 1",
            start = 1_700_000_000_000L,
            end = 1_700_003_600_000L,
            allDay = false,
            color = 0xFFABCDEF.toInt(),
            recurrence = Recurrence.WEEKLY,
            recurrenceUntil = 19_500L,
            exceptions = listOf(19_001L, 19_008L),
            reminders = listOf(0, 5, 15),
            kind = EventKind.TASK,
            completions = listOf(19_001L, 19_015L),
            importance = Importance.MEDIUM,
            people = listOf(EventPerson("Alex", "content://contacts/1")),
            createdProgrammatically = true,
            taskListId = 5L,
        ),
        EventEntity(
            id = 43L,
            calendarId = 9L,
            title = "Holiday",
            start = 1_735_689_600_000L,
            end = 1_735_776_000_000L,
            allDay = true,
            recurrence = Recurrence.YEARLY,
            kind = EventKind.EVENT,
            importance = Importance.LOW,
        ),
    )

    @Test
    fun snapshotRoundTripPreservesEveryFieldAndExactIds() {
        val snapshot = WearSnapshot(
            syncedAtMillis = 1_765_000_000_000L,
            use24Hour = true,
            showTasks = false,
            calendars = calendars,
            events = events,
            themeName = "CHRISTMAS",
        )

        val encoded = WearSyncProtocol.encodeSnapshot(snapshot)

        // Snapshot bytes are gzip-compressed.
        assertEquals(0x1f.toByte(), encoded[0])
        assertEquals(0x8b.toByte(), encoded[1])
        val json = GZIPInputStream(ByteArrayInputStream(encoded)).use { it.readBytes().toString(Charsets.UTF_8) }
        assertFalse(json.contains("people"))

        val decoded = WearSyncProtocol.decodeSnapshot(encoded)
        assertEquals(snapshot.syncedAtMillis, decoded.syncedAtMillis)
        assertEquals(snapshot.use24Hour, decoded.use24Hour)
        assertEquals(snapshot.showTasks, decoded.showTasks)
        assertEquals(snapshot.themeName, decoded.themeName)
        assertEquals(calendars, decoded.calendars)
        // People and phone-only taskListId stay on the phone; every other event field and ID survives 1:1.
        assertEquals(events.map { it.copy(people = emptyList(), taskListId = null) }, decoded.events)
        assertEquals(events.map { it.id }, decoded.events.map { it.id })
        assertEquals(events[0].recurrence, decoded.events[0].recurrence)
        assertEquals(events[0].exceptions, decoded.events[0].exceptions)
        assertEquals(events[0].completions, decoded.events[0].completions)
        assertEquals(events[0].reminders, decoded.events[0].reminders)
        assertEquals(events[0].importance, decoded.events[0].importance)
        assertEquals(events[1].allDay, decoded.events[1].allDay)
        assertEquals(events[0].color, decoded.events[0].color)
        assertEquals(events[0].kind, decoded.events[0].kind)
        assertEquals(events[0].createdProgrammatically, decoded.events[0].createdProgrammatically)
        assertEquals(null, decoded.events[0].taskListId)
        assertEquals(null, decoded.events[1].taskListId)
    }

    @Test
    fun emptySnapshotRoundTrips() {
        val snapshot = WearSnapshot(
            syncedAtMillis = 123L,
            use24Hour = false,
            showTasks = true,
            calendars = emptyList(),
            events = emptyList(),
        )
        assertEquals(snapshot, WearSyncProtocol.decodeSnapshot(WearSyncProtocol.encodeSnapshot(snapshot)))
    }

    @Test
    fun snapshotFromAnOlderPhoneUsesMaterialYou() {
        assertEquals("MATERIAL_YOU", WearSyncProtocol.decodeSnapshotJson("""{"syncedAtMillis":1}""").themeName)
    }

    @Test
    fun setCompletedRequestRoundTrips() {
        val request = SetCompletedRequest(eventId = 42L, epochDay = 19_500L, completed = true)
        val encoded = WearSyncProtocol.encodeSetCompleted(request)
        assertEquals(request, WearSyncProtocol.decodeSetCompleted(encoded))
        val undone = SetCompletedRequest(eventId = 42L, epochDay = 19_500L, completed = false)
        assertEquals(undone, WearSyncProtocol.decodeSetCompleted(WearSyncProtocol.encodeSetCompleted(undone)))
    }

    @Test
    fun deleteEventRequestRoundTripsEveryScope() {
        EditScope.entries.forEach { scope ->
            val request = DeleteEventRequest(eventId = 42L, scope = scope, occurrenceEpochDay = 19_777L)
            val decoded = WearSyncProtocol.decodeDeleteEvent(WearSyncProtocol.encodeDeleteEvent(request))
            assertEquals(request, decoded)
            assertEquals(scope, decoded.scope)
        }
    }

    @Test
    fun toggleCalendarRequestRoundTrips() {
        val hide = ToggleCalendarRequest(calendarId = 7L, visible = false)
        assertEquals(hide, WearSyncProtocol.decodeToggleCalendar(WearSyncProtocol.encodeToggleCalendar(hide)))
        val show = ToggleCalendarRequest(calendarId = 7L, visible = true)
        assertEquals(show, WearSyncProtocol.decodeToggleCalendar(WearSyncProtocol.encodeToggleCalendar(show)))
    }

    @Test
    fun openOnPhoneRequestRoundTripsEventAndTasks() {
        val event = OpenOnPhoneRequest(eventId = 42L, instanceId = 1_700_000_000_000L)
        assertEquals(event, WearSyncProtocol.decodeOpenOnPhone(WearSyncProtocol.encodeOpenOnPhone(event)))
        assertFalse(WearSyncProtocol.decodeOpenOnPhone(WearSyncProtocol.encodeOpenOnPhone(event)).openTasks)

        val tasks = OpenOnPhoneRequest(eventId = 0L, instanceId = 0L, openTasks = true)
        val decodedTasks = WearSyncProtocol.decodeOpenOnPhone(WearSyncProtocol.encodeOpenOnPhone(tasks))
        assertEquals(tasks, decodedTasks)
        assertTrue(decodedTasks.openTasks)
    }

    @Test
    fun createEventRequestRoundTrips() {
        val request = CreateEventRequest(
            calendarId = 7L,
            title = "Dentist",
            start = 1_765_000_000_000L,
            end = 1_765_003_600_000L,
            allDay = false,
            recurrence = Recurrence.WEEKLY,
            kind = EventKind.TASK,
            importance = Importance.HIGH,
            reminders = listOf(0, 15),
        )
        assertEquals(request, WearSyncProtocol.decodeCreateEvent(WearSyncProtocol.encodeCreateEvent(request)))
    }

    @Test
    fun protocolPathsAndCapabilitiesMatchPhoneAndWatch() {
        assertEquals("/lmnaide/wear/snapshot", WearSyncProtocol.DATA_SNAPSHOT_PATH)
        assertEquals("/lmnaide/wear/request_sync", WearSyncProtocol.MSG_REQUEST_SYNC)
        assertEquals("lmnaide_phone_app", WearSyncProtocol.CAPABILITY_PHONE_APP)
        assertEquals("lmnaide_wear_app", WearSyncProtocol.CAPABILITY_WEAR_APP)
        val encoded = WearSyncProtocol.encodeSnapshot(
            WearSnapshot(0L, false, true, emptyList(), emptyList()),
        )
        assertTrue(encoded.isNotEmpty())
        assertArrayEquals(
            WearSyncProtocol.encodeSnapshot(WearSnapshot(0L, false, true, emptyList(), emptyList())),
            encoded,
        )
    }
}
