package dev.lmnaide.calendar.wear

import android.content.Context
import android.os.SystemClock
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.wearsync.CreateEventRequest
import dev.lmnaide.calendar.wearsync.DeleteEventRequest
import dev.lmnaide.calendar.wearsync.OpenOnPhoneRequest
import dev.lmnaide.calendar.wearsync.SetCompletedRequest
import dev.lmnaide.calendar.wearsync.ToggleCalendarRequest
import dev.lmnaide.calendar.wearsync.WearSyncProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

/** Pulls snapshots from the phone, mirrors them in Room and sends watch actions back. */
class WearSyncClient(
    private val context: Context,
    private val repository: CalendarRepository,
    private val wearSettings: WearSettingsRepository,
    private val scope: CoroutineScope,
) {
    /** Reads the last snapshot stored in the Data Layer so a cold start shows data immediately. */
    suspend fun pullCachedSnapshot() {
        try {
            val dataClient = Wearable.getDataClient(context)
            val buffer = dataClient.getDataItems().await()
            val candidates = mutableListOf<Pair<Long, DataItem>>()
            try {
                for (item in buffer) {
                    if (item.uri.path != WearSyncProtocol.DATA_SNAPSHOT_PATH) continue
                    val syncedAt = DataMapItem.fromDataItem(item).dataMap
                        .getLong(WearSyncProtocol.KEY_SYNCED_AT, 0L)
                    candidates += syncedAt to item.freeze()
                }
            } finally {
                buffer.release()
            }
            val (syncedAt, item) = candidates.maxByOrNull { it.first } ?: return
            // Already mirrored. Applying it again would drop changes made on the watch since.
            if (syncedAt <= wearSettings.state.value.syncedAtMillis) return
            val asset = DataMapItem.fromDataItem(item).dataMap
                .getAsset(WearSyncProtocol.KEY_SNAPSHOT_ASSET) ?: return
            val response = dataClient.getFdForAsset(asset).await()
            val bytes = response.inputStream.use { it.readBytes() }
            applySnapshotBytes(bytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No cached snapshot or Play Services unavailable; requestSync will try the phone.
        }
    }

    private val lastRequestAt = AtomicLong(NEVER)

    /** Syncs unless one was asked for within the last minute, so reopening the app doesn't repeat it. */
    suspend fun requestSyncIfStale() {
        val last = lastRequestAt.get()
        val now = SystemClock.elapsedRealtime()
        if (last != NEVER && now - last < MIN_SYNC_GAP_MS) return
        if (lastRequestAt.compareAndSet(last, now)) requestSync()
    }

    suspend fun requestSync() {
        lastRequestAt.set(SystemClock.elapsedRealtime())
        wearSettings.update { it.copy(syncing = true, syncFailed = false) }
        try {
            sendMessage(WearSyncProtocol.MSG_REQUEST_SYNC, ByteArray(0))
        } finally {
            wearSettings.update { it.copy(syncing = false) }
        }
    }

    suspend fun applySnapshotBytes(gzipBytes: ByteArray) {
        try {
            val snapshot = WearSyncProtocol.decodeSnapshot(gzipBytes)
            repository.replaceAllFromSnapshot(snapshot.calendars, snapshot.events)
            wearSettings.update {
                it.copy(
                    syncedAtMillis = snapshot.syncedAtMillis,
                    use24Hour = snapshot.use24Hour,
                    showTasks = snapshot.showTasks,
                    themeName = snapshot.themeName,
                    syncing = false,
                    phoneConnected = true,
                    syncFailed = false,
                )
            }
            WearSurfacesRefresher.refreshAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            wearSettings.update { it.copy(syncing = false, syncFailed = true) }
        }
    }

    suspend fun setTaskCompleted(event: EventEntity, date: LocalDate, completed: Boolean) {
        repository.setCompleted(event.id, date, completed)
        WearSurfacesRefresher.refreshAll(context)
        sendMessage(
            WearSyncProtocol.MSG_SET_COMPLETED,
            WearSyncProtocol.encodeSetCompleted(
                SetCompletedRequest(event.id, date.toEpochDay(), completed),
            ),
        )
    }

    suspend fun deleteEvent(event: EventEntity, scope: EditScope, occurrenceDate: LocalDate) {
        when (scope) {
            EditScope.ALL -> repository.deleteEvent(event)
            EditScope.THIS -> repository.deleteOccurrence(event, occurrenceDate)
            EditScope.FOLLOWING -> repository.deleteFollowing(event, occurrenceDate)
        }
        WearSurfacesRefresher.refreshAll(context)
        sendMessage(
            WearSyncProtocol.MSG_DELETE_EVENT,
            WearSyncProtocol.encodeDeleteEvent(
                DeleteEventRequest(event.id, scope, occurrenceDate.toEpochDay()),
            ),
        )
    }

    suspend fun toggleCalendarVisibility(calendar: CalendarEntity, visible: Boolean) {
        repository.saveCalendar(calendar.copy(visible = visible))
        WearSurfacesRefresher.refreshAll(context)
        sendMessage(
            WearSyncProtocol.MSG_TOGGLE_CALENDAR,
            WearSyncProtocol.encodeToggleCalendar(ToggleCalendarRequest(calendar.id, visible)),
        )
    }

    suspend fun openOnPhone(eventId: Long, instanceId: Long, openTasks: Boolean = false): Boolean =
        sendMessage(
            WearSyncProtocol.MSG_OPEN_ON_PHONE,
            WearSyncProtocol.encodeOpenOnPhone(OpenOnPhoneRequest(eventId, instanceId, openTasks)),
        )

    suspend fun createEvent(event: EventEntity): Boolean {
        repository.saveEvent(event)
        WearSurfacesRefresher.refreshAll(context)
        return sendMessage(
            WearSyncProtocol.MSG_CREATE_EVENT,
            WearSyncProtocol.encodeCreateEvent(
                CreateEventRequest(
                    calendarId = event.calendarId,
                    title = event.title,
                    start = event.start,
                    end = event.end,
                    allDay = event.allDay,
                    recurrence = event.recurrence,
                    kind = event.kind,
                    importance = event.importance,
                    reminders = event.reminders,
                ),
            ),
        )
    }

    /** Fire-and-forget sync request helper for UI callbacks that don't await the result. */
    fun requestSyncAsync(onlyIfStale: Boolean = false) {
        scope.launch { if (onlyIfStale) requestSyncIfStale() else requestSync() }
    }

    private suspend fun sendMessage(path: String, data: ByteArray): Boolean {
        return try {
            val nodeId = findPhoneNode()
            if (nodeId == null) {
                wearSettings.update { it.copy(phoneConnected = false, syncFailed = true) }
                return false
            }
            Wearable.getMessageClient(context).sendMessage(nodeId, path, data).await()
            wearSettings.update { it.copy(phoneConnected = true, syncFailed = false) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            wearSettings.update { it.copy(phoneConnected = false, syncFailed = true) }
            false
        }
    }

    private suspend fun findPhoneNode(): String? {
        val capability = try {
            Wearable.getCapabilityClient(context)
                .getCapability(WearSyncProtocol.CAPABILITY_PHONE_APP, CapabilityClient.FILTER_REACHABLE)
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        capability?.nodes?.firstOrNull()?.id?.let { return it }

        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        return nodes.firstOrNull { it.isNearby }?.id ?: nodes.firstOrNull()?.id
    }

    private companion object {
        const val NEVER = -1L
        const val MIN_SYNC_GAP_MS = 60_000L
    }
}
