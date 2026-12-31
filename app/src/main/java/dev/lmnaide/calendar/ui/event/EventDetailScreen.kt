package dev.lmnaide.calendar.ui.event

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import dev.lmnaide.calendar.reminders.ClockAlarmStatus
import dev.lmnaide.calendar.ui.common.rememberNow
import kotlinx.coroutines.launch
import androidx.compose.material3.FilledTonalButton
import dev.lmnaide.calendar.data.Importance
import android.net.Uri
import androidx.compose.foundation.background
import dev.lmnaide.calendar.contacts.PersonAvatar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.CanadianHolidays
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.ui.common.HolidayBanner
import dev.lmnaide.calendar.ui.common.ApiOriginTitle
import dev.lmnaide.calendar.ui.EventLink
import dev.lmnaide.calendar.ui.common.ConfirmDialog
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.ui.common.Motion
import dev.lmnaide.calendar.sync.EventShareAction
import dev.lmnaide.calendar.ui.common.OptionsDialog
import java.time.LocalDate

private val SheetCorner = 28.dp

/** Buttons sit on dark discs when over a holiday banner, otherwise they keep the bar's own content color. */
@Composable
private fun overBanner(hasBanner: Boolean) =
    if (hasBanner) {
        IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.4f), contentColor = Color.White)
    } else {
        IconButtonDefaults.iconButtonColors(contentColor = LocalContentColor.current)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventDetailScreen(
    onBack: () -> Unit,
    onEdit: (EventLink) -> Unit,
    onOpenEvent: (EventLink) -> Unit,
    viewModel: EventDetailViewModel = viewModel(factory = EventDetailViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    // The event was deleted (here or elsewhere).
    LaunchedEffect(state) { if (state is DetailState.Missing) onBack() }

    val loaded = state as? DetailState.Loaded
    val art = loaded?.let { CanadianHolidays.artFor(it.occurrence.event.title) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                colors = TopAppBarDefaults.topAppBarColors(containerColor = if (art != null) Color.Transparent else MaterialTheme.colorScheme.surface),
                navigationIcon = {
                    IconButton(onClick = onBack, colors = overBanner(art != null)) { Icon(Icons.Default.Close, contentDescription = "Close") }
                },
                actions = {
                    if (loaded != null) {
                        EventShareAction(
                            loaded.occurrence.event.id,
                            loaded.occurrence.event.title,
                            loaded.occurrence.event.recurrence != Recurrence.NONE,
                            overBanner(art != null),
                        )
                        IconButton(onClick = { onEdit(EventLink(loaded.occurrence.event.id, loaded.occurrence.instanceId)) }, colors = overBanner(art != null)) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit")
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }, colors = overBanner(art != null)) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More options")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Duplicate") },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        viewModel.duplicate(loaded.occurrence, onOpenEvent)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete") },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        confirmDelete = true
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (loaded == null) return@Scaffold
        val occurrence = loaded.occurrence
        val event = occurrence.event
        val today = LocalDate.now()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val (whenLine, secondLine) = Fmt.occurrenceWhen(occurrence, settings.use24Hour, today)

        Column(
            Modifier
                .padding(top = if (art != null) 0.dp else padding.calculateTopPadding(), bottom = padding.calculateBottomPadding())
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            if (art != null) {
                Box(Modifier.fillMaxWidth().height(padding.calculateTopPadding() + 128.dp)) { HolidayBanner(art) }
                // Rounded top edge of the page, overlapping the banner without taking up space.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(SheetCorner)
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, 0) { placeable.place(0, -SheetCorner.roundToPx()) }
                        }
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(topStart = SheetCorner, topEnd = SheetCorner)),
                )
            }
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp)) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(18.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(occurrence.color)),
                )
                Spacer(Modifier.width(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionContainer {
                        val titleText = event.title.ifBlank { "(No title)" }
                        if (event.createdProgrammatically) {
                            ApiOriginTitle(titleText)
                        } else {
                            Text(titleText, style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    if (event.isTask) {
                        Text(
                            if (occurrence.completed) "Task, completed" else "Task",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(whenLine, style = MaterialTheme.typography.bodyLarge)
                    secondLine?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    if (event.recurrence != Recurrence.NONE) {
                        val until = event.recurrenceUntil?.let { ", until ${Fmt.dayShort(LocalDate.ofEpochDay(it))}" }.orEmpty()
                        Text(
                            Fmt.recurrence(event.recurrence, event.localStart().toLocalDate()) + until,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            event.importance?.let { importance ->
                DetailRow(icon = Icons.Outlined.Flag, tint = Color(importance.argb)) {
                    Text("${importance.label} importance", style = MaterialTheme.typography.bodyLarge)
                }
            }
            val highAlarms = if (event.importance == Importance.HIGH) {
                val now = rememberNow()
                val revisions by viewModel.clockRevisions.collectAsStateWithLifecycle()
                remember(occurrence, now, revisions) { viewModel.clockAlarms(occurrence) }
            } else emptyList()
            if (highAlarms.isNotEmpty()) {
                ClockAlarmRow(
                    alarms = highAlarms,
                    allDay = event.allDay,
                    eventDate = occurrence.startDate,
                    use24h = settings.use24Hour,
                    today = today,
                ) {
                    scope.launch {
                        sendClockAlarms(context, EventLink(event.id, occurrence.instanceId), manual = true)
                            ?.let { showClockAlarmMessage(context, it) }
                    }
                }
            }
            if (event.location.isNotBlank()) {
                DetailRow(
                    icon = Icons.Outlined.LocationOn,
                    onClick = {
                        val uri = Uri.parse("geo:0,0?q=" + Uri.encode(event.location))
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    },
                ) {
                    Text(event.location, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (highAlarms.isEmpty() && event.reminders.isNotEmpty()) {
                DetailRow(icon = Icons.Outlined.Notifications) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        event.reminders.sorted().forEach {
                            Text(Fmt.reminder(it, event.allDay, settings.use24Hour), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            DetailRow(icon = Icons.Outlined.Event) {
                Text(loaded.calendar?.name ?: "Unknown calendar", style = MaterialTheme.typography.bodyLarge)
            }
            if (event.people.isNotEmpty()) {
                DetailRow(icon = Icons.Outlined.Group) {
                    Column {
                        Text(
                            if (event.people.size == 1) "1 person" else "${event.people.size} people",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        event.people.forEach { person ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(person.lookupUri))) } }
                                    .padding(vertical = 8.dp),
                            ) {
                                PersonAvatar(person, Modifier.size(32.dp))
                                Text(person.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
            if (event.description.isNotBlank()) {
                DetailRow(icon = Icons.AutoMirrored.Outlined.Notes) {
                    SelectionContainer {
                        Text(event.description, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            if (event.isTask) {
                val done = occurrence.completed
                FilledTonalButton(
                    onClick = { viewModel.setCompleted(occurrence, !done) },
                    modifier = Modifier.padding(start = 62.dp, top = 16.dp),
                ) {
                    // The label crossfades and the button resizes to fit, so the change is noticed.
                    AnimatedContent(
                        targetState = done,
                        transitionSpec = {
                            // The old label is gone before the new one appears, so the two never overlap.
                            (fadeIn(Motion.enter(delay = 90)) + scaleIn(Motion.enter(delay = 90), initialScale = 0.9f))
                                .togetherWith(fadeOut(Motion.exit(90)))
                                .using(SizeTransform(clip = false) { _, _ -> Motion.move() })
                        },
                        label = "complete button",
                    ) { shownDone ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (shownDone) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (shownDone) "Mark uncompleted" else "Mark completed")
                        }
                    }
                }
            }
        }

        if (confirmDelete) {
            if (event.recurrence == Recurrence.NONE) {
                ConfirmDialog(
                    title = "Delete event?",
                    text = "“${event.title.ifBlank { "(No title)" }}” will be removed from your calendar." +
                        if (event.importance == Importance.HIGH) " If Clock has alarms for it, delete them in Clock too." else "",
                    confirmLabel = "Delete",
                    onConfirm = { viewModel.delete(occurrence, EditScope.ALL) },
                    onDismiss = { confirmDelete = false },
                )
            } else {
                OptionsDialog(
                    title = "Delete recurring event",
                    options = EditScope.entries,
                    selected = null,
                    label = { it.label },
                    onSelect = {
                        viewModel.delete(occurrence, it)
                        if (event.importance == Importance.HIGH) {
                            showClockAlarmMessage(context, CLOCK_ALARM_DROPPED_MESSAGE)
                        }
                    },
                    onDismiss = { confirmDelete = false },
                )
            }
        }
    }
}

/**
 * Combined notifications and Clock alarms row for an upcoming high-importance occurrence.
 * Shows each reminder offset alongside its exact clock time (omitting the date when same-day).
 */
@Composable
private fun ClockAlarmRow(
    alarms: List<ClockAlarmState>,
    allDay: Boolean,
    eventDate: LocalDate,
    use24h: Boolean,
    today: LocalDate,
    onSend: () -> Unit,
) {
    if (alarms.isEmpty()) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    DetailRow(icon = Icons.Outlined.Alarm) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            alarms.forEach { (alarm, status, sent) ->
                val day = alarm.at.toLocalDate()
                val clockTime = Fmt.time(alarm.at.toLocalTime(), use24h) +
                    if (day == eventDate) "" else ", ${Fmt.dayMedium(day, today)}"
                val offset = Fmt.reminder(alarm.minutes, allDay, use24h)
                val subtitle = when {
                    status == ClockAlarmStatus.UNSUPPORTED_TIME -> "Clock can't use this time because of a clock change"
                    status == ClockAlarmStatus.TOO_EARLY -> null
                    sent -> "Added to Clock"
                    else -> "Not in Clock yet"
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        buildAnnotatedString {
                            append(offset)
                            append(" ")
                            withStyle(SpanStyle(color = muted)) {
                                append("($clockTime)")
                            }
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                        )
                    }
                }
            }
            if (alarms.any { it.status == ClockAlarmStatus.READY && !it.sent }) {
                TextButton(onClick = onSend, modifier = Modifier.padding(top = 2.dp).offset(x = (-12).dp)) { Text("Add to Clock") }
            }
        }
    }
}

@Composable
private fun DetailRow(
    icon: ImageVector,
    tint: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint ?: MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(18.dp))
        Box(Modifier.weight(1f).padding(top = 1.dp)) { content() }
    }
}
