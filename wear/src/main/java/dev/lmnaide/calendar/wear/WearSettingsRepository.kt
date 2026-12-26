package dev.lmnaide.calendar.wear

import android.content.Context
import android.text.format.DateFormat
import androidx.core.content.edit
import dev.lmnaide.calendar.wearsync.DEFAULT_THEME_NAME
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WearSyncState(
    val syncedAtMillis: Long = 0L,
    val use24Hour: Boolean = false,
    val showTasks: Boolean = true,
    val themeName: String = DEFAULT_THEME_NAME,
    val phoneConnected: Boolean = false,
    val syncing: Boolean = false,
    val syncFailed: Boolean = false,
)

/** Persisted mirror of the phone's display preferences plus transient sync status. */
class WearSettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("wear_settings", Context.MODE_PRIVATE)
    private val systemUses24Hour = DateFormat.is24HourFormat(context)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<WearSyncState> = _state.asStateFlow()

    @Synchronized
    fun update(transform: (WearSyncState) -> WearSyncState) {
        val next = transform(_state.value)
        _state.value = next
        prefs.edit {
            putLong(KEY_SYNCED_AT, next.syncedAtMillis)
            putBoolean(KEY_24H, next.use24Hour)
            putBoolean(KEY_SHOW_TASKS, next.showTasks)
            putString(KEY_THEME, next.themeName)
            putBoolean(KEY_PHONE_CONNECTED, next.phoneConnected)
        }
    }

    private fun read() = WearSyncState(
        syncedAtMillis = prefs.getLong(KEY_SYNCED_AT, 0L),
        use24Hour = prefs.getBoolean(KEY_24H, systemUses24Hour),
        showTasks = prefs.getBoolean(KEY_SHOW_TASKS, true),
        themeName = prefs.getString(KEY_THEME, null) ?: DEFAULT_THEME_NAME,
        phoneConnected = prefs.getBoolean(KEY_PHONE_CONNECTED, false),
    )

    private companion object {
        const val KEY_SYNCED_AT = "synced_at"
        const val KEY_24H = "use_24h"
        const val KEY_SHOW_TASKS = "show_tasks"
        const val KEY_THEME = "theme"
        const val KEY_PHONE_CONNECTED = "phone_connected"
    }
}
