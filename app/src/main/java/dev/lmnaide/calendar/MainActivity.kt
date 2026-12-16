package dev.lmnaide.calendar

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import dev.lmnaide.calendar.ui.theme.LocalThemeReveal
import dev.lmnaide.calendar.ui.theme.ThemeReveal
import dev.lmnaide.calendar.ui.theme.ThemeRevealOverlay
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lmnaide.calendar.ui.CalendarNavHost
import dev.lmnaide.calendar.ui.EventLink
import dev.lmnaide.calendar.ui.theme.CalendarTheme
import dev.lmnaide.calendar.ui.theme.AppTheme
import dev.lmnaide.calendar.ui.theme.Snowfall
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import dev.lmnaide.calendar.reminders.ClockAlarmController
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingEditor = MutableStateFlow<String?>(null)
    private val pendingLink = MutableStateFlow<EventLink?>(null)
    private val themeReveal = ThemeReveal()
    private var clockRequest: Job? = null
    private var clockNeedsPass = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)

        val settingsRepository = container.settings
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle()
            val dark = settings.appTheme.isDark(settings.themeMode, isSystemInDarkTheme())
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            CompositionLocalProvider(LocalThemeReveal provides themeReveal) {
                CalendarTheme(darkTheme = dark, theme = settings.appTheme) {
                    CalendarNavHost(pendingLink = pendingLink, onLinkHandled = { pendingLink.value = null }, pendingEditor = pendingEditor, onEditorHandled = { pendingEditor.value = null })
                    if (settings.appTheme == AppTheme.CHRISTMAS) Snowfall(Modifier.fillMaxSize())
                }
            }
        }
        // The reveal draws in its own view above the app, so screen captures for it never include it.
        addContentView(
            ComposeView(this).apply { setContent { ThemeRevealOverlay(themeReveal) } },
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    override fun onResume() {
        super.onResume()
        container.cloud.setForeground(true)
        container.clockAlarms.inFront = true
        addClockAlarms()
    }

    override fun onPause() {
        container.cloud.setForeground(false)
        container.clockAlarms.inFront = false
        // Alarms the app left unsent can go out in the background now.
        container.appScope.launch(Dispatchers.IO) { container.reminders.reschedule() }
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val uri = intent.data
        if (intent.action == Intent.ACTION_VIEW && uri?.scheme == "lmnaide" && uri.host == "add-event") {
            val query = uri.encodedQuery
            if (dev.lmnaide.calendar.domain.SharedEventDraft.parse(query) != null) {
                pendingEditor.value = dev.lmnaide.calendar.ui.Routes.importEvent(query.orEmpty())
            } else {
                android.widget.Toast.makeText(this, "This event could not be opened.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        if (intent.getBooleanExtra("widget_edit", false)) {
            pendingEditor.value = dev.lmnaide.calendar.ui.Routes.newEvent(
                java.time.LocalDate.now(),
                task = intent.getBooleanExtra("widget_task", false),
                text = intent.getStringExtra("widget_text").orEmpty(),
                people = intent.getStringExtra("widget_people") ?: "[]",
                calendarId = intent.getLongExtra("widget_calendar", 0L).takeIf { it != 0L },
            )
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_TASKS, false)) {
            container.settings.update { it.copy(view = dev.lmnaide.calendar.data.CalendarView.TASKS) }
        }
        val eventId = intent.getLongExtra(EXTRA_EVENT_ID, 0L)
        val link = EventLink(eventId, intent.getLongExtra(EXTRA_INSTANCE, 0L))
        if (eventId != 0L) pendingLink.value = link
        // Opening a reminder counts as seeing it, which stops high-importance repeats.
        intent.getStringExtra(EXTRA_REMINDER_KEY)?.let { key ->
            container.appScope.launch { container.reminders.acknowledge(key) }
        }
    }

    /**
     * Clock only takes alarms while lmnaide is in front, so every open sends the next alarm due
     * within a day. Clock closing resumes lmnaide, which sends the one after. The "Add alarms to
     * Clock" notification just opens the app.
     */
    private fun addClockAlarms() {
        container.clockAlarms.clockClosed()
        clockNeedsPass = true
        if (clockRequest?.isActive == true) return
        clockRequest = lifecycleScope.launch {
            while (clockNeedsPass && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                clockNeedsPass = false
                // Clock shows its own confirmation for each alarm, so opening the app adds no message.
                var batch = container.clockAlarms.addDue(this@MainActivity)
                // A background send may have just gone out. Try again once Clock has had its gap.
                while (batch.sent == 0 && batch.waiting > 0 && !batch.unavailable &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    delay(ClockAlarmController.CLOCK_GAP_MS)
                    batch = container.clockAlarms.addDue(this@MainActivity)
                }
            }
            // Picks up notification access granted in Settings and clears the Clock notification.
            container.appScope.launch(Dispatchers.IO) { container.reminders.reschedule() }
        }
    }

    companion object {
        private const val EXTRA_EVENT_ID = "event_id"
        private const val EXTRA_INSTANCE = "instance"
        private const val EXTRA_REMINDER_KEY = "reminder_key"
        private const val EXTRA_OPEN_TASKS = "open_tasks"

        fun tasksIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_TASKS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun eventIntent(context: Context, eventId: Long, instanceId: Long, reminderKey: String? = null): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_EVENT_ID, eventId)
                .putExtra(EXTRA_INSTANCE, instanceId)
                .putExtra(EXTRA_REMINDER_KEY, reminderKey)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
