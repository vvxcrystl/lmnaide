package dev.lmnaide.calendar.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhoneAndroid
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ConfirmationDialog
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.EventEntity
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.WearAppContainer
import dev.lmnaide.calendar.wear.model.occurrenceOf
import dev.lmnaide.calendar.wear.model.scopeLabel
import dev.lmnaide.calendar.wear.model.titleOrPlaceholder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

private sealed interface DetailState {
    data object Loading : DetailState
    data object Missing : DetailState
    data class Loaded(val occurrence: Occurrence, val calendar: CalendarEntity?) : DetailState
}

private enum class PhoneResult { OPENED, NOT_CONNECTED }

private const val RESULT_MS = 2_000L

@Composable
fun EventDetailScreen(
    container: WearAppContainer,
    eventId: Long,
    instanceId: Long,
    use24h: Boolean,
    onSetTaskCompleted: (Occurrence, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val state by remember(container, eventId, instanceId) {
        combine(container.repository.observeEvent(eventId), container.repository.calendars) { event, calendars ->
            if (event == null) {
                DetailState.Missing
            } else {
                val calendar = calendars.firstOrNull { it.id == event.calendarId }
                DetailState.Loaded(occurrenceOf(event, calendar, instanceId), calendar)
            }
        }
    }.collectAsStateWithLifecycle(DetailState.Loading)

    // The event was deleted, here or on the phone.
    LaunchedEffect(state) { if (state is DetailState.Missing) onClose() }

    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var confirmDelete by remember { mutableStateOf(false) }
    var phoneResult by remember { mutableStateOf<PhoneResult?>(null) }

    ScreenScaffold(scrollState = listState) { padding ->
        val (occurrence, calendar) = state as? DetailState.Loaded ?: return@ScreenScaffold
        val event = occurrence.event
        val error = MaterialTheme.colorScheme.error

        TransformingLazyColumn(state = listState, contentPadding = padding) {
            item(key = "title") { Title(occurrence, Modifier.transformedRow(this, spec)) }

            val (whenLine, secondLine) = Fmt.occurrenceWhen(occurrence, use24h, LocalDate.now())
            // Tasks have a due time rather than a range.
            val timeLine = if (event.isTask && !event.allDay) Fmt.occurrenceTime(occurrence, use24h) else secondLine
            detail("when", Icons.Outlined.Schedule, spec, listOfNotNull(whenLine, timeLine))

            if (event.isTask) {
                item(key = "complete") {
                    val done = occurrence.completed
                    Button(
                        onClick = {
                            haptics.tick(done)
                            onSetTaskCompleted(occurrence, !done)
                        },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = if (done) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(),
                        icon = {
                            Icon(
                                if (done) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.Check,
                                contentDescription = null,
                            )
                        },
                    ) { Text(if (done) "Mark uncompleted" else "Mark completed") }
                }
            }

            if (event.recurrence != Recurrence.NONE) detail("repeat", Icons.Outlined.Repeat, spec, listOf(repeats(event)))
            event.importance?.let {
                detail("importance", Icons.Outlined.Flag, spec, listOf("${it.label} importance"), Color(it.argb))
            }
            if (event.location.isNotBlank()) detail("location", Icons.Outlined.LocationOn, spec, listOf(event.location))
            if (event.reminders.isNotEmpty()) {
                val reminders = event.reminders.sorted().map { Fmt.reminder(it, event.allDay, use24h) }
                detail("reminders", Icons.Outlined.Notifications, spec, reminders)
            }
            if (calendar != null) {
                item(key = "calendar") {
                    IconRow(
                        Modifier.transformedRow(this, spec),
                        icon = { Box(Modifier.size(12.dp).background(Color(calendar.color), CircleShape)) },
                    ) { Text(calendar.name, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            if (event.description.isNotBlank()) {
                detail("description", Icons.AutoMirrored.Outlined.Notes, spec, listOf(event.description))
            }

            item(key = "phone") {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            val opened = container.wearSync.openOnPhone(event.id, occurrence.instanceId)
                            phoneResult = if (opened) PhoneResult.OPENED else PhoneResult.NOT_CONNECTED
                        }
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
                ) { Text("Open on phone") }
            }
            item(key = "delete") {
                FilledTonalButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = ButtonDefaults.filledTonalButtonColors(contentColor = error, iconColor = error),
                    icon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                ) { Text("Delete") }
            }
        }

        DeleteDialog(
            event = event,
            visible = confirmDelete,
            onDismiss = { confirmDelete = false },
            onDelete = { editScope ->
                confirmDelete = false
                container.appScope.launch { container.wearSync.deleteEvent(event, editScope, occurrence.startDate) }
                onClose()
            },
        )
    }

    // Text below the icon wraps. Along the edge, "Phone not connected" gets cut off on small watches.
    ConfirmationDialog(
        visible = phoneResult == PhoneResult.OPENED,
        onDismissRequest = { phoneResult = null },
        text = { Text("Opened on phone") },
        colors = ConfirmationDialogDefaults.successColors(),
        durationMillis = RESULT_MS,
    ) { ConfirmationDialogDefaults.SuccessIcon() }
    ConfirmationDialog(
        visible = phoneResult == PhoneResult.NOT_CONNECTED,
        onDismissRequest = { phoneResult = null },
        text = { Text("Phone not connected") },
        colors = ConfirmationDialogDefaults.failureColors(),
        durationMillis = RESULT_MS,
    ) { ConfirmationDialogDefaults.ConnectionFailureIcon() }
}

private fun repeats(event: EventEntity): String {
    val until = event.recurrenceUntil?.let { ", until ${Fmt.dayShort(LocalDate.ofEpochDay(it))}" }.orEmpty()
    return Fmt.recurrence(event.recurrence, event.localStart().toLocalDate()) + until
}

/** Centered, so a round screen's narrow top doesn't cut into it. */
@Composable
private fun Title(occurrence: Occurrence, modifier: Modifier) {
    val style = MaterialTheme.typography.titleLarge
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    Row(
        modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        // Centered on the title's first line.
        Box(Modifier.height(lineHeight), contentAlignment = Alignment.Center) {
            Box(Modifier.size(14.dp).background(Color(occurrence.color), RoundedCornerShape(4.dp)))
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                occurrence.event.titleOrPlaceholder,
                style = style,
                textDecoration = if (occurrence.completed) TextDecoration.LineThrough else null,
            )
            if (occurrence.isTask) {
                Text(
                    if (occurrence.completed) "Task, completed" else "Task",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun TransformingLazyColumnScope.detail(
    key: String,
    icon: ImageVector,
    spec: TransformationSpec,
    lines: List<String>,
    tint: Color? = null,
) = item(key = key) {
    IconRow(
        Modifier.transformedRow(this, spec),
        icon = {
            Icon(
                icon,
                contentDescription = null,
                tint = tint ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    ) {
        Column { lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
    }
}

@Composable
private fun DeleteDialog(event: EventEntity, visible: Boolean, onDismiss: () -> Unit, onDelete: (EditScope) -> Unit) {
    val spec = rememberTransformationSpec()
    val title = if (event.isTask) "Delete task?" else "Delete event?"
    if (event.recurrence == Recurrence.NONE) {
        AlertDialog(
            visible = visible,
            onDismissRequest = onDismiss,
            edgeButton = {
                AlertDialogDefaults.EdgeButton(
                    onClick = { onDelete(EditScope.ALL) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Delete") }
            },
            title = { Text(title) },
            text = { Text(event.titleOrPlaceholder) },
            transformationSpec = spec,
        )
    } else {
        AlertDialog(
            visible = visible,
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = { Text(event.titleOrPlaceholder) },
            transformationSpec = spec,
        ) {
            items(EditScope.entries) { scope ->
                FilledTonalButton(
                    onClick = { onDelete(scope) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                ) { Text(scopeLabel(scope, event.isTask)) }
            }
        }
    }
}
