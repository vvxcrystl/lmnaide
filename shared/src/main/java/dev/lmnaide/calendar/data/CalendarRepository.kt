package dev.lmnaide.calendar.data

import androidx.room.withTransaction
import dev.lmnaide.calendar.domain.CanadianHolidays
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.movedEvent
import dev.lmnaide.calendar.domain.futureEventsNeedingReminderUpdate
import dev.lmnaide.calendar.sync.CloudDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class CalendarRepository(database: () -> AppDatabase, scope: CoroutineScope) {
    // Construct Room on the collecting worker, not while Application is launching.
    val db by lazy(database)
    private val calendarDao by lazy { db.calendarDao() }
    private val eventDao by lazy { db.eventDao() }
    private val taskListDao by lazy { db.taskListDao() }

    // The calendar, drawer, reminders and quick add all consume these same snapshots.
    // Replay only real query results: an artificial empty list could clear reminder alarms.
    val calendars: Flow<List<CalendarEntity>> = flow { emitAll(calendarDao.observeAll()) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)
    val taskLists: Flow<List<TaskListEntity>> = flow { emitAll(taskListDao.observeAll()) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)
    val events: Flow<List<EventEntity>> = flow { emitAll(eventDao.observeAll()) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)

    fun observeEvent(id: Long): Flow<EventEntity?> = flow { emitAll(eventDao.observe(id)) }
        .flowOn(Dispatchers.IO)

    suspend fun getEvent(id: Long): EventEntity? = eventDao.get(id)

    suspend fun getAllEvents(): List<EventEntity> = eventDao.getAll()

    suspend fun getAllCalendars(): List<CalendarEntity> = calendarDao.getAll()

    suspend fun getAllTaskLists(): List<TaskListEntity> = taskListDao.getAll()

    suspend fun saveTaskList(list: TaskListEntity): Long =
        if (list.id == 0L) taskListDao.insert(list) else list.id.also { taskListDao.update(list) }

    suspend fun deleteTaskList(list: TaskListEntity) {
        CloudDatabase.withOperationGroup(db) {
            db.withTransaction {
                eventDao.clearTaskList(list.id)
                taskListDao.delete(list)
            }
        }
    }

    suspend fun ensureDefaults() {
        if (calendarDao.count() == 0) {
            calendarDao.insert(CalendarEntity(name = "Personal", color = EventColorArgb.PEACOCK))
            calendarDao.insert(CalendarEntity(name = "Work", color = EventColorArgb.GRAPE, defaultImportance = Importance.HIGH))
        }
    }

    /** Adds a calendar of Canadian holidays once; deleting or hiding it afterwards sticks. */
    suspend fun seedHolidays(settings: HolidaySeedStore) {
        if (settings.holidaysSeeded) {
            renameLegacyHolidaysCalendar()
            recolorHolidays(settings)
            return
        }
        db.withTransaction {
            val calendarId = calendarDao.insert(
                CalendarEntity(name = CanadianHolidays.CALENDAR_NAME, color = CanadianHolidays.COLOR),
            )
            CanadianHolidays.all.forEach { holiday ->
                CanadianHolidays.occurrences(holiday).forEach { date ->
                    val start = EventEntity.toStored(date.atStartOfDay(), allDay = true)
                    eventDao.insert(
                        EventEntity(
                            calendarId = calendarId,
                            title = holiday.title,
                            description = holiday.description,
                            start = start,
                            end = EventEntity.toStored(date.plusDays(1).atStartOfDay(), allDay = true),
                            allDay = true,
                            recurrence = if (holiday.fixed) Recurrence.YEARLY else Recurrence.NONE,
                        ),
                    )
                }
            }
        }
        settings.holidaysSeeded = true
        settings.holidaysRecolored = true
    }

    /** Renames the original seeded calendar without overriding a name the user chose. */
    private suspend fun renameLegacyHolidaysCalendar() {
        calendarDao.observeAll().first()
            .filter { it.name == CanadianHolidays.PREVIOUS_CALENDAR_NAME }
            .forEach { calendarDao.update(it.copy(name = CanadianHolidays.CALENDAR_NAME)) }
    }

    /** The calendar first shipped in red; moves it to the teal color unless it was changed since. */
    private suspend fun recolorHolidays(settings: HolidaySeedStore) {
        if (settings.holidaysRecolored) return
        calendarDao.observeAll().first()
            .filter { it.name == CanadianHolidays.CALENDAR_NAME && it.color == EventColorArgb.TOMATO }
            .forEach { calendarDao.update(it.copy(color = CanadianHolidays.COLOR)) }
        settings.holidaysRecolored = true
    }

    suspend fun saveEvent(event: EventEntity): Long =
        if (event.id == 0L) eventDao.insert(event) else event.id.also { eventDao.update(event) }

    suspend fun deleteEvent(event: EventEntity) = eventDao.delete(event)

    suspend fun saveCalendar(calendar: CalendarEntity) {
        if (calendar.id == 0L) calendarDao.insert(calendar) else calendarDao.update(calendar)
    }

    /**
     * Saves [calendar] and, when an existing calendar's default notifications changed, updates all
     * future events in that calendar to match.
     */
    suspend fun saveCalendarWithReminders(
        calendar: CalendarEntity,
        appDefaultReminderMinutes: Int?,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ) {
        val normalized = calendar.copy(defaultReminders = calendar.defaultReminders?.distinct()?.sorted())
        if (normalized.id == 0L) {
            calendarDao.insert(normalized)
            return
        }
        db.withTransaction {
            val previous = calendarDao.get(normalized.id)
            calendarDao.update(normalized)
            if (previous != null) {
                val updated = futureEventsNeedingReminderUpdate(
                    previous = previous,
                    calendar = normalized,
                    events = eventDao.getByCalendar(normalized.id),
                    appDefaultReminderMinutes = appDefaultReminderMinutes,
                    now = now,
                    zone = zone,
                )
                updated.forEach { eventDao.update(it) }
            }
        }
    }

    /** Updates every future event in [calendar] whose reminders differ from its default reminders. */
    suspend fun applyCalendarRemindersToFutureEvents(
        calendar: CalendarEntity,
        appDefaultReminderMinutes: Int?,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int =
        db.withTransaction {
            val updated = futureEventsNeedingReminderUpdate(
                previous = calendar,
                calendar = calendar,
                events = eventDao.getByCalendar(calendar.id),
                appDefaultReminderMinutes = appDefaultReminderMinutes,
                now = now,
                zone = zone,
                force = true,
            )
            updated.forEach { eventDao.update(it) }
            updated.size
        }

    suspend fun deleteCalendar(calendar: CalendarEntity) = calendarDao.delete(calendar)

    /** Replaces the local mirror atomically with a snapshot from the connected phone. */
    suspend fun replaceAllFromSnapshot(calendars: List<CalendarEntity>, events: List<EventEntity>) {
        db.withTransaction {
            eventDao.deleteAll()
            calendarDao.deleteAll()
            if (calendars.isNotEmpty()) calendarDao.insertAll(calendars)
            if (events.isNotEmpty()) eventDao.insertAll(events)
        }
    }

    /** Removes a single occurrence from a recurring series. */
    suspend fun deleteOccurrence(event: EventEntity, occurrenceDate: LocalDate) {
        CloudDatabase.withOperationGroup(db) {
            eventDao.update(event.copy(exceptions = event.exceptions + occurrenceDate.toEpochDay()))
        }
    }

    /** Ends a recurring series before [occurrenceDate], deleting it entirely if nothing remains. */
    suspend fun deleteFollowing(event: EventEntity, occurrenceDate: LocalDate) {
        CloudDatabase.withOperationGroup(db) {
            if (occurrenceDate <= event.localStart().toLocalDate()) {
                eventDao.delete(event)
            } else {
                eventDao.update(event.copy(recurrenceUntil = occurrenceDate.minusDays(1).toEpochDay()))
            }
        }
    }

    /** Replaces one occurrence of a series with a standalone [replacement] event. */
    suspend fun replaceOccurrence(series: EventEntity, occurrenceDate: LocalDate, replacement: EventEntity): Long =
        CloudDatabase.withOperationGroup(db) {
            db.withTransaction {
                eventDao.update(series.copy(exceptions = series.exceptions + occurrenceDate.toEpochDay()))
                eventDao.insert(replacement.copy(id = 0))
            }
        }

    /** Splits a series at [occurrenceDate]; [replacement] becomes the new tail of the series. */
    suspend fun replaceFollowing(
        series: EventEntity,
        occurrenceDate: LocalDate,
        replacement: EventEntity,
        splitExceptions: List<Long> = emptyList(),
    ): Long =
        CloudDatabase.withOperationGroup(db) {
            db.withTransaction {
                if (occurrenceDate <= series.localStart().toLocalDate()) {
                    eventDao.update(replacement.copy(id = series.id))
                    series.id
                } else {
                    eventDao.update(series.copy(recurrenceUntil = occurrenceDate.minusDays(1).toEpochDay()))
                    eventDao.insert(replacement.copy(id = 0, exceptions = splitExceptions))
                }
            }
        }

    /** Move only the occurrence the user picked up. Sync may have changed it during the drag. */
    suspend fun moveOccurrence(occurrence: Occurrence, start: LocalDateTime, scope: EditScope?): MovedEvent? =
        db.withTransaction {
            val series = occurrence.event
            if (eventDao.get(series.id) != series) return@withTransaction null
            val moved = movedEvent(series, occurrence, start, scope)
            val date = occurrence.startDate
            val id = when (scope) {
                EditScope.THIS -> replaceOccurrence(series, date, moved)
                EditScope.FOLLOWING -> replaceFollowing(series, date, moved, splitExceptions = moved.exceptions)
                null, EditScope.ALL -> saveEvent(moved)
            }
            // A split changes two rows. Undo both together only if neither has been edited since.
            val saved = moved.copy(id = id)
            val remaining = if (id != series.id) eventDao.get(series.id) else null
            MovedEvent(id) {
                CloudDatabase.withOperationGroup(db) {
                    db.withTransaction undo@{
                        if (eventDao.get(id) != saved) return@undo false
                        if (remaining != null) {
                            if (eventDao.get(series.id) != remaining) return@undo false
                            eventDao.delete(saved)
                        }
                        eventDao.update(series)
                        true
                    }
                }
            }
        }

    class MovedEvent(val eventId: Long, val undo: suspend () -> Boolean)

    /** Marks one occurrence of a task as done or not done. */
    suspend fun setCompleted(eventId: Long, occurrenceDate: LocalDate, done: Boolean) {
        val task = eventDao.get(eventId) ?: return
        val day = occurrenceDate.toEpochDay()
        val completions = if (done) (task.completions + day).distinct() else task.completions - day
        eventDao.update(task.copy(completions = completions))
    }

    suspend fun duplicate(event: EventEntity, start: LocalDateTime? = null): Long {
        val copy = if (start == null) {
            event
        } else {
            val length = event.end - event.start
            val stored = EventEntity.toStored(start, event.allDay)
            event.copy(start = stored, end = stored + length)
        }
        return eventDao.insert(copy.copy(id = 0, exceptions = emptyList(), completions = emptyList(), createdProgrammatically = false))
    }
}
