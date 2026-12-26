package dev.lmnaide.calendar.wearsync

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Pushes the phone's calendar mirror to the Wear OS Data Layer whenever calendars, events or
 * display settings change. Absent Wear/GMS services fail quietly so non-watch phones are unaffected.
 */
class PhoneWearSync(
    private val context: Context,
    private val repository: CalendarRepository,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private var started = false

    @OptIn(FlowPreview::class)
    fun start() {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) {
            combine(repository.calendars, repository.events, settings.settings) { calendars, events, prefs ->
                WearSnapshot(
                    syncedAtMillis = System.currentTimeMillis(),
                    use24Hour = prefs.use24Hour,
                    showTasks = prefs.showTasks,
                    calendars = calendars,
                    events = events,
                    themeName = prefs.appTheme.name,
                )
            }
                .debounce(800)
                .collect { snapshot -> push(snapshot) }
        }
    }

    fun pushNow() {
        scope.launch(Dispatchers.IO) {
            try {
                push(
                    WearSnapshot(
                        syncedAtMillis = System.currentTimeMillis(),
                        use24Hour = settings.settings.value.use24Hour,
                        showTasks = settings.settings.value.showTasks,
                        calendars = repository.getAllCalendars(),
                        events = repository.getAllEvents(),
                        themeName = settings.settings.value.appTheme.name,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Without Play Services or a watch there is nothing to push to.
            }
        }
    }

    private suspend fun push(snapshot: WearSnapshot) {
        try {
            val request = PutDataMapRequest.create(WearSyncProtocol.DATA_SNAPSHOT_PATH).apply {
                dataMap.putLong(WearSyncProtocol.KEY_SYNCED_AT, snapshot.syncedAtMillis)
                dataMap.putAsset(
                    WearSyncProtocol.KEY_SNAPSHOT_ASSET,
                    Asset.createFromBytes(WearSyncProtocol.encodeSnapshot(snapshot)),
                )
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(request).awaitOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No Wear OS app, Google Play Services missing, or Data Layer unavailable.
        }
    }

    private suspend fun <T> Task<T>.awaitOrNull(): T? = try {
        await()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
