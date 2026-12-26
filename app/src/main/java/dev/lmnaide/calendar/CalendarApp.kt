package dev.lmnaide.calendar

import android.app.Application
import android.content.Context
import dev.lmnaide.calendar.data.AppDatabase
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.SettingsRepository
import dev.lmnaide.calendar.reminders.ReminderScheduler
import dev.lmnaide.calendar.reminders.ClockAlarmController
import dev.lmnaide.calendar.sync.CloudSyncHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class CalendarApp : Application(), CloudSyncHost {
    lateinit var container: AppContainer
        private set

    override val cloud get() = container.cloud

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        dev.lmnaide.calendar.widget.AgendaWidgetProvider.refresh(this)
    }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
    }
}

class AppContainer(private val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val repository = CalendarRepository({ AppDatabase.build(context) }, appScope)
    val settings = SettingsRepository(context)
    val cloud = dev.lmnaide.calendar.sync.CloudSync(context, repository, appScope)
    val wearSync = dev.lmnaide.calendar.wearsync.PhoneWearSync(context, repository, settings, appScope)
    val clockAlarms by lazy { ClockAlarmController(context, repository) }
    val reminders by lazy { ReminderScheduler(context, repository, settings, clockAlarms) }

    fun start() {
        wearSync.start()
        appScope.launch {
            kotlinx.coroutines.flow.combine(repository.events, repository.calendars, settings.settings) { _, _, _ -> Unit }
                .collectLatest { dev.lmnaide.calendar.widget.AgendaWidgetProvider.refresh(context) }
        }
        appScope.launch(Dispatchers.IO) {
            repository.ensureDefaults()
            repository.seedHolidays(settings)
            cloud.start()
        }
        appScope.launch(Dispatchers.IO) {
            // Reminder scheduling must start even if cloud seed mapping or sync startup fails.
            repository.events.collectLatest { reminders.reschedule() }
        }
    }
}

val Context.container: AppContainer get() = (applicationContext as CalendarApp).container
