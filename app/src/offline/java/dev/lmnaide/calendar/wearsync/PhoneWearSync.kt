package dev.lmnaide.calendar.wearsync

import android.content.Context
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope

/** Offline flavor: no Watch bridge, Play Services, or companion code. */
class PhoneWearSync(
    context: Context,
    repository: CalendarRepository,
    settings: SettingsRepository,
    scope: CoroutineScope,
) {
    fun start() = Unit

    fun pushNow() = Unit
}
