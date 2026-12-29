package dev.lmnaide.calendar.wear.ui

import android.app.Activity
import android.app.RemoteInput
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.input.RemoteInputIntentHelper
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.EventKind
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.CalendarMatcher
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.SmartEventParser
import dev.lmnaide.calendar.domain.SmartEventResult
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.WearAppContainer
import dev.lmnaide.calendar.wear.model.cleanSpeechTranscript
import kotlinx.coroutines.launch
import java.time.LocalDateTime

private const val KEY_QUICK_ADD = "quick_add_input"
private const val DEFAULT_DURATION_MIN = 60
private const val DEFAULT_REMINDER_MIN = 30

/** Dictate or type an event or task, review the parsed preview, and save to the watch and phone. */
@Composable
fun QuickAddScreen(
    container: WearAppContainer,
    use24h: Boolean,
    initialText: String?,
    onClose: () -> Unit,
) {
    val calendars by container.repository.calendars.collectAsStateWithLifecycle(emptyList())
    val history by container.repository.events.collectAsStateWithLifecycle(emptyList())
    val initialCleaned = remember(initialText) { initialText?.let(::cleanSpeechTranscript).orEmpty() }
    var rawText by remember(initialText) { mutableStateOf(initialCleaned) }
    var taskOverride by remember(initialText) { mutableStateOf<Boolean?>(null) }
    var saving by remember { mutableStateOf(false) }
    var launched by remember(initialText) { mutableStateOf(initialCleaned.isNotEmpty()) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = RemoteInput.getResultsFromIntent(result.data)
                ?.getCharSequence(KEY_QUICK_ADD)
                ?.toString()
                ?.let(::cleanSpeechTranscript)
                .orEmpty()
            if (spoken.isNotEmpty()) {
                rawText = spoken
                taskOverride = null
            } else if (rawText.isEmpty()) {
                onClose()
            }
        } else if (rawText.isEmpty()) {
            onClose()
        }
    }

    fun launchInput() {
        val remoteInput = RemoteInput.Builder(KEY_QUICK_ADD)
            .setLabel("What, and when?")
            .build()
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(remoteInput))
        launcher.launch(intent)
    }

    LaunchedEffect(Unit) {
        if (!launched) {
            launched = true
            launchInput()
        }
    }

    val isTask = taskOverride ?: SmartEventParser.looksLikeTask(rawText)
    val now = remember(rawText, isTask) { LocalDateTime.now() }
    val today = now.toLocalDate()
    val parsed = remember(rawText, isTask, now) {
        if (rawText.isBlank()) null
        else SmartEventParser.parse(rawText, today, DEFAULT_DURATION_MIN, task = isTask, now = now)
    }
    val draft = (parsed as? SmartEventResult.Success)?.event
    val calendar = remember(draft, calendars, history) {
        pickCalendar(draft?.title, calendars, history)
    }
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()

    ScreenScaffold(
        scrollState = listState,
        edgeButton = {
            when {
                draft != null && calendar != null -> EdgeButton(
                    enabled = !saving,
                    onClick = {
                        saving = true
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        val entity = EventEntity(
                            calendarId = calendar.id,
                            title = draft.title,
                            start = EventEntity.toStored(draft.start, draft.allDay),
                            end = EventEntity.toStored(draft.end, draft.allDay),
                            allDay = draft.allDay,
                            recurrence = draft.recurrence,
                            reminders = if (isTask) listOf(0) else calendar.newEventReminders(DEFAULT_REMINDER_MIN),
                            kind = if (isTask) EventKind.TASK else EventKind.EVENT,
                            importance = calendar.defaultImportance,
                        )
                        scope.launch {
                            container.wearSync.createEvent(entity)
                            onClose()
                        }
                    },
                ) { Text("Save") }

                rawText.isNotEmpty() -> EdgeButton(onClick = ::launchInput) { Text("Try again") }
            }
        },
    ) { padding ->
        TransformingLazyColumn(state = listState, contentPadding = padding) {
            when {
                draft != null && calendar != null -> {
                    val importance = calendar.defaultImportance
                    val color = importance?.argb ?: calendar.color
                    val previewOccurrence = Occurrence(
                        event = EventEntity(
                            calendarId = calendar.id,
                            title = draft.title,
                            start = EventEntity.toStored(draft.start, draft.allDay),
                            end = EventEntity.toStored(draft.end, draft.allDay),
                            allDay = draft.allDay,
                            recurrence = draft.recurrence,
                            kind = if (isTask) EventKind.TASK else EventKind.EVENT,
                            importance = importance,
                        ),
                        start = draft.start,
                        end = draft.end,
                        color = color,
                        calendarName = calendar.name,
                    )
                    item(key = "title") {
                        Row(
                            Modifier
                                .transformedRow(this, spec)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(14.dp).background(Color(color), RoundedCornerShape(4.dp)))
                            Text(
                                draft.title,
                                style = MaterialTheme.typography.titleLarge,
                                textAlign = TextAlign.Start,
                            )
                        }
                    }
                    val (whenLine, secondLine) = Fmt.occurrenceWhen(previewOccurrence, use24h, today)
                    val timeLine = if (isTask && !draft.allDay) Fmt.occurrenceTime(previewOccurrence, use24h) else secondLine
                    item(key = "when") {
                        IconRow(
                            Modifier.transformedRow(this, spec),
                            icon = { Icon(Icons.Outlined.Schedule, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        ) {
                            androidx.compose.foundation.layout.Column {
                                listOfNotNull(whenLine, timeLine).forEach {
                                    Text(it, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    if (draft.recurrence != Recurrence.NONE) {
                        item(key = "repeat") {
                            IconRow(
                                Modifier.transformedRow(this, spec),
                                icon = { Icon(Icons.Outlined.Repeat, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            ) {
                                Text(Fmt.recurrence(draft.recurrence, draft.start.toLocalDate()), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (importance != null) {
                        item(key = "importance") {
                            IconRow(
                                Modifier.transformedRow(this, spec),
                                icon = { Icon(Icons.Outlined.Flag, null, tint = Color(importance.argb)) },
                            ) {
                                Text("${importance.label} importance", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    item(key = "calendar") {
                        IconRow(
                            Modifier.transformedRow(this, spec),
                            icon = { Box(Modifier.size(12.dp).background(Color(calendar.color), CircleShape)) },
                        ) {
                            Text(calendar.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    item(key = "task") {
                        SwitchButton(
                            checked = isTask,
                            onCheckedChange = { taskOverride = it },
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                            transformation = SurfaceTransformation(spec),
                        ) { Text("Task") }
                    }
                    item(key = "redictate") {
                        FilledTonalButton(
                            onClick = ::launchInput,
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                            transformation = SurfaceTransformation(spec),
                            icon = { Icon(Icons.Outlined.Mic, contentDescription = null) },
                        ) { Text("Speak again") }
                    }
                }

                parsed is SmartEventResult.NeedsDetails -> {
                    item(key = "heard") {
                        Text(
                            "“$rawText”",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.transformedRow(this, spec).padding(horizontal = 12.dp),
                        )
                    }
                    item(key = "hint") {
                        QuietText(parsed.message, Modifier.transformedRow(this, spec))
                    }
                }

                draft != null && calendar == null -> {
                    item(key = "unsynced") {
                        QuietText("Not synced", Modifier.transformedRow(this, spec))
                    }
                }
            }
        }
    }
}

internal fun pickCalendar(
    title: String?,
    calendars: List<CalendarEntity>,
    history: List<EventEntity>,
): CalendarEntity? {
    if (calendars.isEmpty()) return null
    val fallback = calendars.firstOrNull { it.visible } ?: calendars.first()
    if (title.isNullOrBlank()) return fallback
    return CalendarMatcher.match(title, calendars, history)?.calendar ?: fallback
}
