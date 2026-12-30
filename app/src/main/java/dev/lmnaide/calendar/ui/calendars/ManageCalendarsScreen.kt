package dev.lmnaide.calendar.ui.calendars

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import dev.lmnaide.calendar.ui.common.Motion
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.SyncLimits
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.ui.common.ColorDot
import dev.lmnaide.calendar.ui.common.ConfirmDialog
import dev.lmnaide.calendar.ui.common.EventColors
import dev.lmnaide.calendar.ui.common.appViewModelFactory
import dev.lmnaide.calendar.ui.common.contentColor
import dev.lmnaide.calendar.ui.event.ImportanceSelector
import dev.lmnaide.calendar.ui.event.TimedReminders
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.ui.common.AddReminderDialog
import dev.lmnaide.calendar.data.Settings
import dev.lmnaide.calendar.data.SettingsRepository
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AssistChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ManageCalendarsViewModel(private val repository: CalendarRepository, settingsRepository: SettingsRepository) : ViewModel() {
    val settings: StateFlow<Settings> = settingsRepository.settings

    val calendars: StateFlow<List<CalendarEntity>> = repository.calendars
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var isSaving by mutableStateOf(false)
        private set

    fun save(calendar: CalendarEntity, onSaved: () -> Unit = {}) {
        if (isSaving) return
        isSaving = true
        viewModelScope.launch {
            try {
                // Keep the write running even if the screen closes right as it finishes.
                withContext(NonCancellable) {
                    repository.saveCalendarWithReminders(calendar, settings.value.defaultReminderMinutes)
                }
                onSaved()
            } finally {
                isSaving = false
            }
        }
    }

    fun delete(calendar: CalendarEntity) {
        viewModelScope.launch { repository.deleteCalendar(calendar) }
    }

    fun applyRemindersToUpcoming(calendar: CalendarEntity, onDone: (Int) -> Unit = {}) {
        if (isSaving) return
        isSaving = true
        viewModelScope.launch {
            try {
                val count = withContext(NonCancellable) {
                    repository.applyCalendarRemindersToFutureEvents(calendar, settings.value.defaultReminderMinutes)
                }
                onDone(count)
            } finally {
                isSaving = false
            }
        }
    }

    companion object {
        val Factory = appViewModelFactory { container, _ -> ManageCalendarsViewModel(container.repository, container.settings) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageCalendarsScreen(
    onBack: () -> Unit,
    editCalendarId: Long? = null,
    viewModel: ManageCalendarsViewModel = viewModel(factory = ManageCalendarsViewModel.Factory),
) {
    val calendars by viewModel.calendars.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<CalendarEntity?>(null) }
    var deleting by remember { mutableStateOf<CalendarEntity?>(null) }
    // Long-pressing a calendar in the drawer opens it here for editing, and closing returns there.
    // The request stays saved until then, so the dialog comes back after a rotation.
    var editRequest by rememberSaveable { mutableStateOf(editCalendarId) }
    LaunchedEffect(calendars, editRequest) {
        val id = editRequest ?: return@LaunchedEffect
        if (editing != null || calendars.isEmpty()) return@LaunchedEffect
        editing = calendars.firstOrNull { it.id == id }
        // Deleted before the screen opened: drop the request, so a later close doesn't leave the screen.
        if (editing == null) editRequest = null
    }
    val closeEditor = {
        editing = null
        if (editRequest != null) {
            editRequest = null
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Calendars") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val unused = EventColors.entries.firstOrNull { c -> calendars.none { it.color == c.argb } }
                            editing = CalendarEntity(name = "", color = (unused ?: EventColors.Peacock).argb)
                        },
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add calendar")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            item {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column {
                        calendars.forEach { calendar ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable { editing = calendar }
                                    .padding(start = 20.dp, end = 4.dp),
                            ) {
                                ColorDot(Color(calendar.color), size = 16.dp)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(calendar.name, style = MaterialTheme.typography.bodyLarge)
                                    if (calendar.keywordList.isNotEmpty()) {
                                        Text(
                                            calendar.keywordList.joinToString(", "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                IconButton(onClick = { deleting = calendar }, enabled = calendars.size > 1) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete ${calendar.name}")
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "Hidden calendars stay here; toggle visibility from the menu on the main screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                )
            }
        }
    }

    editing?.let { calendar ->
        CalendarDialog(
            initial = calendar,
            settings = settings,
            isSaving = viewModel.isSaving,
            onSave = { updated -> viewModel.save(updated) { closeEditor() } },
            onApplyToUpcoming = { updated -> viewModel.applyRemindersToUpcoming(updated) { closeEditor() } },
            onDismiss = { if (!viewModel.isSaving) closeEditor() },
        )
    }
    deleting?.let { calendar ->
        ConfirmDialog(
            title = "Delete “${calendar.name}”?",
            text = "All events in this calendar will be deleted. This can't be undone.",
            confirmLabel = "Delete",
            onConfirm = { viewModel.delete(calendar) },
            onDismiss = { deleting = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarDialog(
    initial: CalendarEntity,
    settings: Settings,
    isSaving: Boolean,
    onSave: (CalendarEntity) -> Unit,
    onApplyToUpcoming: (CalendarEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var color by remember(initial.id) { mutableStateOf(initial.color) }
    var keywords by remember(initial.id) { mutableStateOf(initial.keywords) }
    var importance by remember(initial.id) { mutableStateOf(initial.defaultImportance) }
    var reminders by remember(initial.id) { mutableStateOf(initial.defaultReminders) }
    var publicDetails by remember(initial.id) { mutableStateOf(initial.publicDetails) }
    val normalizedKeywords = keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
    val normalizedReminders = reminders?.distinct()?.sorted()
    val oldEffective = initial.newEventReminders(settings.defaultReminderMinutes).distinct().sorted()
    val newEffective = (normalizedReminders ?: listOfNotNull(settings.defaultReminderMinutes)).distinct().sorted()
    val updatesFutureEvents = initial.id != 0L && oldEffective != newEffective
    var confirmApplyUpcoming by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "New calendar" else "Edit calendar") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(SyncLimits.CALENDAR_NAME) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = keywords,
                    onValueChange = { keywords = it.take(SyncLimits.KEYWORDS) },
                    label = { Text("Keywords") },
                    placeholder = { Text("produce, shift") },
                    supportingText = { Text("Quick add sends matching items here") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ImportanceSelector(importance, label = "Default importance") { importance = it }
                DefaultRemindersSelector(
                    reminders = reminders,
                    appDefault = settings.defaultReminderMinutes,
                    accent = Color(color),
                    use24h = settings.use24Hour,
                    updatesFutureEvents = updatesFutureEvents,
                    canApplyToUpcoming = initial.id != 0L && !updatesFutureEvents,
                    onApplyToUpcoming = { confirmApplyUpcoming = true },
                    onChange = { reminders = it },
                )
                if (dev.lmnaide.calendar.BuildConfig.CLOUD_ENABLED) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Share details publicly", style = MaterialTheme.typography.bodyLarge)
                            Text("On your Public link, show titles, notes, locations and this calendar's name. Off shows only busy times.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = publicDetails, onCheckedChange = { publicDetails = it })
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    EventColors.entries.forEach { option ->
                        val selected = option.argb == color
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .then(
                                    if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier,
                                )
                                .clickable { color = option.argb }
                                .padding(4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            ColorDot(option.color, size = 28.dp)
                            // Qualified because the enclosing row's scoped overload isn't allowed here.
                            androidx.compose.animation.AnimatedVisibility(
                                visible = selected,
                                enter = fadeIn(Motion.enter(Motion.SHORT)) + scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), initialScale = 0.4f),
                                exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.6f),
                            ) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = option.label,
                                    tint = option.color.contentColor(),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            color = color,
                            keywords = normalizedKeywords,
                            defaultImportance = importance,
                            defaultReminders = normalizedReminders,
                            publicDetails = publicDetails,
                        ),
                    )
                },
                enabled = !isSaving &&
                    SyncLimits.validCalendar(name.trim(), normalizedKeywords) &&
                    (normalizedReminders == null || SyncLimits.validReminders(normalizedReminders)),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") } },
    )
    if (confirmApplyUpcoming) {
        ConfirmDialog(
            title = "Apply to upcoming events?",
            text = "Replaces custom notifications on upcoming events in this calendar with these notifications.",
            confirmLabel = "Apply",
            onConfirm = {
                confirmApplyUpcoming = false
                onApplyToUpcoming(initial.copy(defaultReminders = normalizedReminders))
            },
            onDismiss = { confirmApplyUpcoming = false },
        )
    }
}

/**
 * Notifications for events in this calendar. Null follows the app's default notification until
 * one is added or removed here. Changing an existing calendar updates its upcoming events too.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DefaultRemindersSelector(
    reminders: List<Int>?,
    appDefault: Int?,
    accent: Color,
    use24h: Boolean,
    updatesFutureEvents: Boolean,
    canApplyToUpcoming: Boolean = false,
    onApplyToUpcoming: (() -> Unit)? = null,
    onChange: (List<Int>?) -> Unit,
) {
    val shown = (reminders ?: listOfNotNull(appDefault)).distinct().sorted()
    var picking by remember { mutableStateOf(false) }
    Column {
        Text("Default notifications", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.animateContentSize(Motion.move()),
        ) {
            shown.forEach { minutes ->
                InputChip(
                    selected = false,
                    onClick = { onChange(shown - minutes) },
                    label = { Text(Fmt.reminder(minutes, allDay = false, use24h = use24h)) },
                    leadingIcon = { Icon(Icons.Outlined.Notifications, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp)) },
                    trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) },
                    shape = CircleShape,
                    border = null,
                    // A wash of the calendar's color ties these to the swatch picked below.
                    colors = InputChipDefaults.inputChipColors(containerColor = accent.copy(alpha = 0.18f).compositeOver(MaterialTheme.colorScheme.surfaceContainerHigh)),
                )
            }
            if (shown.size < SyncLimits.REMINDERS) {
                AssistChip(
                    onClick = { picking = true },
                    label = { Text("Add") },
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    shape = CircleShape,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Text(
                when {
                    updatesFutureEvents && reminders == null -> "Updates upcoming events to match Settings"
                    updatesFutureEvents && shown.isEmpty() -> "Turns off notifications for upcoming and new events"
                    updatesFutureEvents -> "Updates upcoming events and applies to new ones"
                    reminders == null -> "Same as your default notification in Settings"
                    shown.isEmpty() -> "Events in this calendar won't notify you"
                    else -> "Events in this calendar use these notifications"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (reminders != null) {
                TextButton(onClick = { onChange(null) }) { Text("Use Settings") }
            }
        }
        if (canApplyToUpcoming && onApplyToUpcoming != null) {
            TextButton(onClick = onApplyToUpcoming) { Text("Apply to upcoming events") }
        }
    }
    if (picking) {
        AddReminderDialog(
            presets = TimedReminders,
            existing = shown,
            allDay = false,
            use24h = use24h,
            onAdd = { minutes -> onChange((shown + minutes).sorted()) },
            onDismiss = { picking = false },
        )
    }
}
