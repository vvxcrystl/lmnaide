package dev.lmnaide.calendar.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dev.lmnaide.calendar.wearsync.WearSyncProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Applies snapshots pushed by the phone's Data Layer bridge. */
class WearSyncListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        val items = mutableListOf<DataItem>()
        for (event in dataEvents) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val item = event.dataItem
            if (item.uri.path == WearSyncProtocol.DATA_SNAPSHOT_PATH) items += item.freeze()
        }
        if (items.isEmpty()) return

        val appContainer = applicationContext.wearContainer
        val dataClient = Wearable.getDataClient(applicationContext)
        for (item in items) {
            appContainer.appScope.launch(Dispatchers.IO) {
                try {
                    val asset = DataMapItem.fromDataItem(item).dataMap
                        .getAsset(WearSyncProtocol.KEY_SNAPSHOT_ASSET) ?: return@launch
                    val response = dataClient.getFdForAsset(asset).await()
                    val bytes = response.inputStream.use { it.readBytes() }
                    appContainer.wearSync.applySnapshotBytes(bytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A corrupt or unavailable asset leaves the existing mirror intact.
                }
            }
        }
    }
}
