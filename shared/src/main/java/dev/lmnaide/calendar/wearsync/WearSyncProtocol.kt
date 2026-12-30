package dev.lmnaide.calendar.wearsync

import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EditScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** The theme until the phone says otherwise. */
const val DEFAULT_THEME_NAME = "MATERIAL_YOU"

/** Everything the watch needs to mirror the phone's calendar. IDs match the phone's rows 1:1. */
data class WearSnapshot(
    val syncedAtMillis: Long,
    val use24Hour: Boolean,
    val showTasks: Boolean,
    val calendars: List<CalendarEntity>,
    val events: List<EventEntity>,
    /** The name of the phone's `AppTheme`. */
    val themeName: String = DEFAULT_THEME_NAME,
)

data class SetCompletedRequest(val eventId: Long, val epochDay: Long, val completed: Boolean)

data class DeleteEventRequest(val eventId: Long, val scope: EditScope, val occurrenceEpochDay: Long)

data class ToggleCalendarRequest(val calendarId: Long, val visible: Boolean)

data class OpenOnPhoneRequest(val eventId: Long, val instanceId: Long, val openTasks: Boolean = false)

data class CreateEventRequest(
    val calendarId: Long,
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    val recurrence: Recurrence,
    val kind: EventKind,
    val importance: Importance?,
    val reminders: List<Int>,
)

object WearSyncProtocol {
    const val DATA_SNAPSHOT_PATH = "/lmnaide/wear/snapshot"
    const val KEY_SNAPSHOT_ASSET = "snapshot_gzip"
    const val KEY_SYNCED_AT = "synced_at"
    const val MSG_REQUEST_SYNC = "/lmnaide/wear/request_sync"
    const val MSG_SET_COMPLETED = "/lmnaide/wear/set_completed"
    const val MSG_DELETE_EVENT = "/lmnaide/wear/delete_event"
    const val MSG_TOGGLE_CALENDAR = "/lmnaide/wear/toggle_calendar"
    const val MSG_OPEN_ON_PHONE = "/lmnaide/wear/open_on_phone"
    const val MSG_CREATE_EVENT = "/lmnaide/wear/create_event"
    const val CAPABILITY_PHONE_APP = "lmnaide_phone_app"
    const val CAPABILITY_WEAR_APP = "lmnaide_wear_app"

    fun encodeSnapshot(snapshot: WearSnapshot): ByteArray =
        gzip(encodeSnapshotJson(snapshot).toByteArray(Charsets.UTF_8))

    fun decodeSnapshot(bytes: ByteArray): WearSnapshot =
        decodeSnapshotJson(ungzip(bytes).toString(Charsets.UTF_8))

    fun encodeSnapshotJson(snapshot: WearSnapshot): String = JSONObject().apply {
        put("syncedAtMillis", snapshot.syncedAtMillis)
        put("use24Hour", snapshot.use24Hour)
        put("showTasks", snapshot.showTasks)
        put("themeName", snapshot.themeName)
        put("calendars", JSONArray().apply { snapshot.calendars.forEach { put(calendarToJson(it)) } })
        put("events", JSONArray().apply { snapshot.events.forEach { put(eventToJson(it)) } })
    }.toString()

    fun decodeSnapshotJson(json: String): WearSnapshot {
        val root = JSONObject(json)
        return WearSnapshot(
            syncedAtMillis = root.optLong("syncedAtMillis", 0L),
            use24Hour = root.optBoolean("use24Hour", false),
            showTasks = root.optBoolean("showTasks", true),
            calendars = root.optJSONArray("calendars").objects { calendarFromJson(it) },
            events = root.optJSONArray("events").objects { eventFromJson(it) },
            // Phones on an older version don't send one.
            themeName = root.optString("themeName", DEFAULT_THEME_NAME),
        )
    }

    fun encodeSetCompleted(request: SetCompletedRequest): ByteArray = JSONObject().apply {
        put("eventId", request.eventId)
        put("epochDay", request.epochDay)
        put("completed", request.completed)
    }.toString().toByteArray(Charsets.UTF_8)

    fun decodeSetCompleted(data: ByteArray): SetCompletedRequest {
        val json = JSONObject(data.toString(Charsets.UTF_8))
        return SetCompletedRequest(
            eventId = json.getLong("eventId"),
            epochDay = json.getLong("epochDay"),
            completed = json.getBoolean("completed"),
        )
    }

    fun encodeDeleteEvent(request: DeleteEventRequest): ByteArray = JSONObject().apply {
        put("eventId", request.eventId)
        put("scope", request.scope.name)
        put("occurrenceEpochDay", request.occurrenceEpochDay)
    }.toString().toByteArray(Charsets.UTF_8)

    fun decodeDeleteEvent(data: ByteArray): DeleteEventRequest {
        val json = JSONObject(data.toString(Charsets.UTF_8))
        return DeleteEventRequest(
            eventId = json.getLong("eventId"),
            scope = json.getEnum<EditScope>("scope"),
            occurrenceEpochDay = json.getLong("occurrenceEpochDay"),
        )
    }

    fun encodeToggleCalendar(request: ToggleCalendarRequest): ByteArray = JSONObject().apply {
        put("calendarId", request.calendarId)
        put("visible", request.visible)
    }.toString().toByteArray(Charsets.UTF_8)

    fun decodeToggleCalendar(data: ByteArray): ToggleCalendarRequest {
        val json = JSONObject(data.toString(Charsets.UTF_8))
        return ToggleCalendarRequest(
            calendarId = json.getLong("calendarId"),
            visible = json.getBoolean("visible"),
        )
    }

    fun encodeOpenOnPhone(request: OpenOnPhoneRequest): ByteArray = JSONObject().apply {
        put("eventId", request.eventId)
        put("instanceId", request.instanceId)
        put("openTasks", request.openTasks)
    }.toString().toByteArray(Charsets.UTF_8)

    fun decodeOpenOnPhone(data: ByteArray): OpenOnPhoneRequest {
        val json = JSONObject(data.toString(Charsets.UTF_8))
        return OpenOnPhoneRequest(
            eventId = json.getLong("eventId"),
            instanceId = json.getLong("instanceId"),
            openTasks = json.optBoolean("openTasks", false),
        )
    }

    fun encodeCreateEvent(request: CreateEventRequest): ByteArray = JSONObject().apply {
        put("calendarId", request.calendarId)
        put("title", request.title)
        put("start", request.start)
        put("end", request.end)
        put("allDay", request.allDay)
        put("recurrence", request.recurrence.name)
        put("kind", request.kind.name)
        put("importance", request.importance?.name ?: JSONObject.NULL)
        put("reminders", JSONArray().apply { request.reminders.forEach { put(it) } })
    }.toString().toByteArray(Charsets.UTF_8)

    fun decodeCreateEvent(data: ByteArray): CreateEventRequest {
        val json = JSONObject(data.toString(Charsets.UTF_8))
        return CreateEventRequest(
            calendarId = json.getLong("calendarId"),
            title = json.getString("title"),
            start = json.getLong("start"),
            end = json.getLong("end"),
            allDay = json.getBoolean("allDay"),
            recurrence = enumOrNull<Recurrence>(json.optStringOrNull("recurrence")) ?: Recurrence.NONE,
            kind = enumOrNull<EventKind>(json.optStringOrNull("kind")) ?: EventKind.EVENT,
            importance = json.optStringOrNull("importance")?.let { enumOrNull<Importance>(it) },
            reminders = json.optJSONArray("reminders").ints(),
        )
    }

    private fun calendarToJson(calendar: CalendarEntity): JSONObject = JSONObject().apply {
        put("id", calendar.id)
        put("name", calendar.name)
        put("color", calendar.color)
        put("visible", calendar.visible)
        put("publicDetails", calendar.publicDetails)
        put("keywords", calendar.keywords)
        put("defaultImportance", calendar.defaultImportance?.name ?: JSONObject.NULL)
        put(
            "defaultReminders",
            calendar.defaultReminders?.let { values -> JSONArray().apply { values.forEach { put(it) } } }
                ?: JSONObject.NULL,
        )
    }

    private fun calendarFromJson(json: JSONObject): CalendarEntity = CalendarEntity(
        id = json.optLong("id", 0L),
        name = json.optString("name", ""),
        color = json.optInt("color", 0),
        visible = json.optBoolean("visible", true),
        publicDetails = json.optBoolean("publicDetails", false),
        keywords = json.optString("keywords", ""),
        defaultImportance = json.optStringOrNull("defaultImportance")?.let { enumOrNull<Importance>(it) },
        defaultReminders = json.optJSONArray("defaultReminders").intsOrNull(),
    )

    private fun eventToJson(event: EventEntity): JSONObject = JSONObject().apply {
        put("id", event.id)
        put("calendarId", event.calendarId)
        put("title", event.title)
        put("description", event.description)
        put("location", event.location)
        put("start", event.start)
        put("end", event.end)
        put("allDay", event.allDay)
        put("color", event.color ?: JSONObject.NULL)
        put("recurrence", event.recurrence.name)
        put("recurrenceUntil", event.recurrenceUntil ?: JSONObject.NULL)
        put("exceptions", JSONArray().apply { event.exceptions.forEach { put(it) } })
        put("reminders", JSONArray().apply { event.reminders.forEach { put(it) } })
        put("kind", event.kind.name)
        put("completions", JSONArray().apply { event.completions.forEach { put(it) } })
        put("importance", event.importance?.name ?: JSONObject.NULL)
        put("createdProgrammatically", event.createdProgrammatically)
        put("taskListId", event.taskListId ?: JSONObject.NULL)
    }

    private fun eventFromJson(json: JSONObject): EventEntity = EventEntity(
        id = json.optLong("id", 0L),
        calendarId = json.optLong("calendarId", 0L),
        title = json.optString("title", ""),
        description = json.optString("description", ""),
        location = json.optString("location", ""),
        start = json.optLong("start", 0L),
        end = json.optLong("end", 0L),
        allDay = json.optBoolean("allDay", false),
        color = json.optNullableInt("color"),
        recurrence = enumOrNull<Recurrence>(json.optStringOrNull("recurrence")) ?: Recurrence.NONE,
        recurrenceUntil = json.optNullableLong("recurrenceUntil"),
        exceptions = json.optJSONArray("exceptions").longs(),
        reminders = json.optJSONArray("reminders").ints(),
        kind = enumOrNull<EventKind>(json.optStringOrNull("kind")) ?: EventKind.EVENT,
        completions = json.optJSONArray("completions").longs(),
        importance = json.optStringOrNull("importance")?.let { enumOrNull<Importance>(it) },
        // People are device-local contacts and never leave the phone.
        people = emptyList(),
        createdProgrammatically = json.optBoolean("createdProgrammatically", false),
        taskListId = json.optNullableLong("taskListId"),
    )

    private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
        name?.let { value -> enumValues<T>().firstOrNull { it.name == value } }

    private inline fun <reified T : Enum<T>> JSONObject.getEnum(name: String): T {
        val value = getString(name)
        return enumOrNull<T>(value) ?: error("Unknown $name: $value")
    }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name, "")

    private fun JSONObject.optNullableLong(name: String): Long? =
        if (!has(name) || isNull(name)) null else getLong(name)

    private fun JSONObject.optNullableInt(name: String): Int? =
        if (!has(name) || isNull(name)) null else getInt(name)

    private inline fun <T> JSONArray?.objects(transform: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).map { transform(getJSONObject(it)) }
    }

    private fun JSONArray?.intsOrNull(): List<Int>? {
        if (this == null) return null
        return (0 until length()).map { getInt(it) }
    }

    private fun JSONArray?.ints(): List<Int> {
        if (this == null) return emptyList()
        return (0 until length()).map { getInt(it) }
    }

    private fun JSONArray?.longs(): List<Long> {
        if (this == null) return emptyList()
        return (0 until length()).map { getLong(it) }
    }

    private fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    private fun ungzip(bytes: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
}
