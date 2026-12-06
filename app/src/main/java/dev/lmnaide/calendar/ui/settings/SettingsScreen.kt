package dev.lmnaide.calendar.ui.settings

import android.os.Build
import androidx.compose.runtime.remember
import dev.lmnaide.calendar.reminders.ClockAlarmController
import dev.lmnaide.calendar.container
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lmnaide.calendar.BuildConfig
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.Settings
import dev.lmnaide.calendar.data.SettingsRepository
import dev.lmnaide.calendar.data.ThemeMode
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.ui.common.OptionsDialog
import dev.lmnaide.calendar.ui.common.appViewModelFactory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

class SettingsViewModel(
    private val repository: CalendarRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val settings = settingsRepository.settings
    val calendars: StateFlow<List<CalendarEntity>> = repository.calendars
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun update(transform: (Settings) -> Settings) = settingsRepository.update(transform)
    fun shareDetails(calendar: CalendarEntity, enabled: Boolean) {
        viewModelScope.launch { repository.saveCalendar(calendar.copy(publicDetails = enabled)) }
    }

    companion object {
        val Factory = appViewModelFactory { container, _ -> SettingsViewModel(container.repository, container.settings) }
    }
}

private enum class SettingsDialog { WeekStart, Duration, Reminder, DefaultCalendar }

/** A page of Settings. Sync only exists in the Cloud build. */
enum class SettingsPage(val label: String, val summary: String, val icon: ImageVector) {
    General("General", "Week start, 24-hour time, left-handed layout, Clock alarms, new event defaults", Icons.Outlined.Tune),
    Appearance("Appearance", "Color scheme and theme", Icons.Outlined.Palette),
    Sync("Sync", "Cloud sync and public calendar details", Icons.Outlined.Cloud),
}

private val Durations = listOf(15, 30, 45, 60, 90, 120)
private val Reminders = listOf<Int?>(null, 0, 5, 10, 15, 30, 60, 24 * 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    page: SettingsPage?,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onManageCalendars: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val calendars by viewModel.calendars.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    val defaultCalendar = calendars.firstOrNull { it.id == settings.defaultCalendarId } ?: calendars.firstOrNull()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page?.label ?: "Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            when (page) {
                // Like Android's own Settings: one page per topic, listed here.
                null -> {
                    Section(title = null) {
                        SettingsPage.entries.filter { it != SettingsPage.Sync || BuildConfig.CLOUD_ENABLED }.forEach { entry ->
                            PageRow(entry) { onOpenPage(entry) }
                        }
                    }
                    Section(title = null) {
                        ClickRow(title = "Version", value = BuildConfig.VERSION_NAME, onClick = null)
                    }
                }
                SettingsPage.General -> {
                    Section("Calendar") {
                        ClickRow(
                            title = "Start of the week",
                            value = settings.weekStartOverride?.fullName()
                                ?: "Locale default (${WeekFields.of(LocalConfiguration.current.locales[0]).firstDayOfWeek.fullName()})",
                            onClick = { dialog = SettingsDialog.WeekStart },
                        )
                        RowDivider()
                        SwitchRow(
                            title = "24-hour time",
                            subtitle = Fmt.time(LocalTime.of(15, 30), settings.use24Hour),
                            checked = settings.use24Hour,
                            onCheckedChange = { on -> viewModel.update { it.copy(use24Hour = on) } },
                        )
                        RowDivider()
                        SwitchRow(
                            title = "Left-handed",
                            subtitle = "Put the create button and Save on the left",
                            checked = settings.leftHanded,
                            onCheckedChange = { on -> viewModel.update { it.copy(leftHanded = on) } },
                        )
                        RowDivider()
                        ClickRow(title = "Manage calendars", value = "${calendars.size} calendars", onClick = onManageCalendars, chevron = true)
                    }

                    Section("Clock alarms") {
                        val context = LocalContext.current
                        var automatic by remember { mutableStateOf(context.container.clockAlarms.canAddInBackground(context)) }
                        // The permission is changed in Android's Settings, so check again on return.
                        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                            automatic = context.container.clockAlarms.canAddInBackground(context)
                        }
                        ClickRow(
                            title = "Add Clock alarms automatically",
                            value = if (automatic) "On. Alarms for high importance items go to Clock without opening lmnaide"
                            else "Off. Allow \"Display over other apps\" so alarms reach Clock without opening lmnaide",
                            onClick = { runCatching { context.startActivity(ClockAlarmController.backgroundPermissionIntent(context)) } },
                            chevron = true,
                        )
                    }

                    Section("New events") {
                        ClickRow(
                            title = "Default calendar",
                            value = defaultCalendar?.name.orEmpty(),
                            onClick = { dialog = SettingsDialog.DefaultCalendar },
                        )
                        RowDivider()
                        ClickRow(
                            title = "Default duration",
                            value = Fmt.duration(settings.defaultDurationMinutes),
                            onClick = { dialog = SettingsDialog.Duration },
                        )
                        RowDivider()
                        ClickRow(
                            title = "Default notification",
                            value = reminderLabel(settings.defaultReminderMinutes),
                            onClick = { dialog = SettingsDialog.Reminder },
                        )
                    }
                }
                // The top bar already names the page.
                SettingsPage.Appearance -> Section(title = null) {
                    ThemePicker(
                        themeMode = settings.themeMode,
                        appTheme = settings.appTheme,
                        onThemeMode = { mode -> viewModel.update { it.copy(themeMode = mode) } },
                        onAppTheme = { theme -> viewModel.update { it.copy(appTheme = theme) } },
                    )
                }
                SettingsPage.Sync -> {
                    dev.lmnaide.calendar.sync.CloudSettings()
                    Section("Public calendar details") {
                        calendars.forEachIndexed { index, calendar ->
                            if (index > 0) RowDivider()
                            SwitchRow(
                                title = calendar.name,
                                subtitle = "Share details publicly. Off shows only busy times.",
                                checked = calendar.publicDetails,
                                onCheckedChange = { viewModel.shareDetails(calendar, it) },
                            )
                        }
                    }
                }
            }
        }
    }

    when (dialog) {
        SettingsDialog.WeekStart -> OptionsDialog(
            title = "Start of the week",
            options = listOf(null, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY),
            selected = settings.weekStartOverride,
            label = { it?.fullName() ?: "Locale default" },
            onSelect = { day -> viewModel.update { it.copy(weekStartOverride = day) } },
            onDismiss = { dialog = null },
        )
        SettingsDialog.Duration -> OptionsDialog(
            title = "Default duration",
            options = Durations,
            selected = settings.defaultDurationMinutes,
            label = { Fmt.duration(it) },
            onSelect = { minutes -> viewModel.update { it.copy(defaultDurationMinutes = minutes) } },
            onDismiss = { dialog = null },
        )
        SettingsDialog.Reminder -> OptionsDialog(
            title = "Default notification",
            options = Reminders,
            selected = settings.defaultReminderMinutes,
            label = ::reminderLabel,
            onSelect = { minutes -> viewModel.update { it.copy(defaultReminderMinutes = minutes) } },
            onDismiss = { dialog = null },
        )
        SettingsDialog.DefaultCalendar -> OptionsDialog(
            title = "Default calendar",
            options = calendars,
            selected = defaultCalendar,
            label = { it.name },
            onSelect = { calendar -> viewModel.update { it.copy(defaultCalendarId = calendar.id) } },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

private fun DayOfWeek.fullName() = getDisplayName(TextStyle.FULL, Locale.getDefault())

private fun reminderLabel(minutes: Int?) = when (minutes) {
    null -> "None"
    0 -> "At time of event"
    else -> "${Fmt.duration(minutes)} before"
}

@Composable
private fun Section(title: String?, content: @Composable () -> Unit) {
    if (title == null) {
        Spacer(Modifier.height(16.dp))
    } else {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp),
        )
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column { content() }
    }
}

/** A page's icon in a tinted circle, its name and what's on it, as in Android's Settings. */
@Composable
private fun PageRow(page: SettingsPage, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            Icon(page.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(page.label, style = MaterialTheme.typography.bodyLarge)
            Text(page.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ClickRow(title: String, value: String, onClick: (() -> Unit)?, chevron: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (chevron) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
