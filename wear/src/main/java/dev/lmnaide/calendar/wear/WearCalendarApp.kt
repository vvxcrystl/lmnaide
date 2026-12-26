package dev.lmnaide.calendar.wear

import android.app.Application
import android.content.Context
import dev.lmnaide.calendar.data.AppDatabase
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.domain.EventIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WearCalendarApp : Application() {
    lateinit var container: WearAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = WearAppContainer(this)
        container.start()
    }
}

class WearAppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val repository = CalendarRepository({ AppDatabase.build(context) }, appScope)
    val wearSettings = WearSettingsRepository(context)
    val wearSync = WearSyncClient(context, repository, wearSettings, appScope)

    /** Everything the screens show. Emits only once the database has been read. */
    val index: Flow<EventIndex> = combine(
        repository.events,
        repository.calendars,
        wearSettings.state.map { it.showTasks }.distinctUntilChanged(),
        ::EventIndex,
    ).flowOn(Dispatchers.Default)

    /** A one-off read for tiles and complications. */
    suspend fun loadIndex(): EventIndex = withContext(Dispatchers.IO) {
        EventIndex(repository.getAllEvents(), repository.getAllCalendars(), wearSettings.state.value.showTasks)
    }

    fun start() {
        appScope.launch(Dispatchers.IO) {
            // Load the last snapshot immediately, then ask the phone for a fresh one.
            wearSync.pullCachedSnapshot()
            wearSync.requestSyncIfStale()
        }
    }
}

val Context.wearContainer: WearAppContainer
    get() = (applicationContext as WearCalendarApp).container
