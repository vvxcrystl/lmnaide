package dev.lmnaide.calendar.wearsync

import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import dev.lmnaide.calendar.MainActivity
import dev.lmnaide.calendar.container
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.domain.EditScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Receives watch actions over the Wear OS Data Layer and applies them to the phone database. */
class PhoneWearListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        val data = messageEvent.data
        when (messageEvent.path) {
            WearSyncProtocol.MSG_REQUEST_SYNC -> container.wearSync.pushNow()
            WearSyncProtocol.MSG_SET_COMPLETED -> {
                val request = runCatching { WearSyncProtocol.decodeSetCompleted(data) }.getOrNull() ?: return
                container.appScope.launch(Dispatchers.IO) {
                    container.repository.getEvent(request.eventId) ?: return@launch
                    container.repository.setCompleted(
                        request.eventId,
                        LocalDate.ofEpochDay(request.epochDay),
                        request.completed,
                    )
                }
            }
            WearSyncProtocol.MSG_DELETE_EVENT -> {
                val request = runCatching { WearSyncProtocol.decodeDeleteEvent(data) }.getOrNull() ?: return
                container.appScope.launch(Dispatchers.IO) {
                    val event = container.repository.getEvent(request.eventId) ?: return@launch
                    val date = LocalDate.ofEpochDay(request.occurrenceEpochDay)
                    when (request.scope) {
                        EditScope.ALL -> container.repository.deleteEvent(event)
                        EditScope.THIS -> container.repository.deleteOccurrence(event, date)
                        EditScope.FOLLOWING -> container.repository.deleteFollowing(event, date)
                    }
                }
            }
            WearSyncProtocol.MSG_TOGGLE_CALENDAR -> {
                val request = runCatching { WearSyncProtocol.decodeToggleCalendar(data) }.getOrNull() ?: return
                container.appScope.launch(Dispatchers.IO) {
                    val calendar = container.repository.getAllCalendars()
                        .firstOrNull { it.id == request.calendarId } ?: return@launch
                    container.repository.saveCalendar(calendar.copy(visible = request.visible))
                }
            }
            WearSyncProtocol.MSG_OPEN_ON_PHONE -> {
                val request = runCatching { WearSyncProtocol.decodeOpenOnPhone(data) }.getOrNull() ?: return
                val intent = if (request.openTasks) {
                    MainActivity.tasksIntent(this)
                } else {
                    MainActivity.eventIntent(this, request.eventId, request.instanceId)
                }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Listener callbacks run on a background handler thread.
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    runCatching { startActivity(intent) }
                }
            }
            WearSyncProtocol.MSG_CREATE_EVENT -> {
                val request = runCatching { WearSyncProtocol.decodeCreateEvent(data) }.getOrNull() ?: return
                container.appScope.launch(Dispatchers.IO) {
                    val calendars = container.repository.getAllCalendars()
                    val calendar = calendars.firstOrNull { it.id == request.calendarId }
                        ?: calendars.firstOrNull { it.visible }
                        ?: calendars.firstOrNull()
                        ?: return@launch
                    container.repository.saveEvent(
                        EventEntity(
                            calendarId = calendar.id,
                            title = request.title,
                            start = request.start,
                            end = request.end,
                            allDay = request.allDay,
                            recurrence = request.recurrence,
                            reminders = request.reminders,
                            kind = request.kind,
                            importance = request.importance,
                        ),
                    )
                }
            }
        }
    }
}
