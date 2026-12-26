package dev.lmnaide.calendar.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.WearSyncState
import dev.lmnaide.calendar.wear.model.ScheduleRow
import dev.lmnaide.calendar.wear.model.dayHeader
import dev.lmnaide.calendar.wear.model.lastSynced
import dev.lmnaide.calendar.wear.model.scheduleRows
import dev.lmnaide.calendar.wear.model.syncProblem
import dev.lmnaide.calendar.wear.model.taskDue
import dev.lmnaide.calendar.wear.model.tasksDue
import dev.lmnaide.calendar.wear.model.timeOnDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime

private data class ScheduleContent(val rows: List<ScheduleRow>, val tasksDue: Int)

/** The next 30 days, starting with today. */
@Composable
fun ScheduleScreen(
    index: EventIndex?,
    sync: WearSyncState,
    onOpenEvent: (Occurrence) -> Unit,
    onSetTaskCompleted: (Occurrence, Boolean) -> Unit,
    onOpenTasks: () -> Unit,
    onOpenCalendars: () -> Unit,
    onQuickAdd: () -> Unit,
    onSync: () -> Unit,
) {
    val now by rememberNow()
    val content by produceState<ScheduleContent?>(null, index, now, sync.showTasks) {
        if (index == null) return@produceState
        value = withContext(Dispatchers.Default) {
            ScheduleContent(scheduleRows(index, now, sync.showTasks), tasksDue(index, now.toLocalDate()))
        }
    }
    val hold = rememberTickHold<ScheduleContent>()
    val shown = hold.held ?: content ?: return
    val (rows, due) = shown
    // The first sync replaces the prompt with a new list, which should open at the top.
    val listState = key(rows.isEmpty()) { rememberTransformingLazyColumnState() }
    val spec = rememberTransformationSpec()
    val onToggleTask: (Occurrence) -> Unit = { onSetTaskCompleted(it, hold.toggle(it, shown)) }

    ScreenScaffold(
        scrollState = listState,
        edgeButton = {
            EdgeButton(onClick = onSync, enabled = !sync.syncing) { Text(if (sync.syncing) "Syncing" else "Sync") }
        },
    ) { padding ->
        TransformingLazyColumn(state = listState, contentPadding = padding) {
            if (rows.isEmpty()) {
                item(key = "empty") {
                    val emptyText = if (sync.syncedAtMillis == 0L) {
                        syncProblem(sync) ?: if (sync.syncing) "Syncing" else "Not synced"
                    } else {
                        "Nothing planned"
                    }
                    QuietText(emptyText, Modifier.fillMaxWidth())
                }
            }
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                ScheduleRowItem(row, now, sync.use24Hour, spec, hold::isDone, onOpenEvent, onToggleTask, onOpenTasks)
            }
            // Until the first sync there are no tasks or calendars to open.
            if (sync.syncedAtMillis != 0L) {
                item(key = "quick_add") {
                    FilledTonalButton(
                        onClick = onQuickAdd,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                    ) { Text("Quick add") }
                }
                item(key = "tasks") {
                    FilledTonalButton(
                        onClick = onOpenTasks,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        icon = { Icon(Icons.Outlined.TaskAlt, contentDescription = null) },
                        secondaryLabel = if (due > 0) ({ Text("$due due") }) else null,
                    ) { Text("Tasks") }
                }
                item(key = "calendars") {
                    FilledTonalButton(
                        onClick = onOpenCalendars,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        icon = { Icon(Icons.Outlined.CalendarMonth, contentDescription = null) },
                    ) { Text("Calendars") }
                }
                syncProblem(sync)?.let { problem ->
                    item(key = "status") {
                        QuietText(problem, Modifier.transformedRow(this, spec))
                    }
                }
            }
        }
    }
}

/** What went wrong with the last sync, and how old the data is. [now] is only read so the age keeps up. */
@Composable
fun SyncStatus(sync: WearSyncState, now: LocalDateTime, modifier: Modifier = Modifier) {
    val age = remember(sync.syncedAtMillis, now) {
        lastSynced(sync.syncedAtMillis, System.currentTimeMillis())
    }
    val problem = syncProblem(sync)
    // Before the first sync, the problem says enough on its own.
    QuietText(listOfNotNull(problem, age.takeIf { problem == null || sync.syncedAtMillis != 0L }).joinToString("\n"), modifier)
}

@Composable
private fun TransformingLazyColumnItemScope.ScheduleRowItem(
    row: ScheduleRow,
    now: LocalDateTime,
    use24h: Boolean,
    spec: TransformationSpec,
    isDone: (Occurrence) -> Boolean,
    onOpenEvent: (Occurrence) -> Unit,
    onToggleTask: (Occurrence) -> Unit,
    onOpenTasks: () -> Unit,
) {
    val today = now.toLocalDate()
    val cardModifier = Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem()
    when (row) {
        is ScheduleRow.Month -> MonthBanner(
            row.month,
            today,
            modifier = Modifier.transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        )

        is ScheduleRow.Day -> ListHeader(
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
            contentColor = if (row.date == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        ) {
            if (row.date == today) TodayHeader(today) else Text(dayHeader(row.date, today))
        }

        is ScheduleRow.Event -> EventCard(
            occurrence = row.occurrence,
            time = timeOnDay(row.occurrence, row.date, use24h),
            now = now,
            onClick = { onOpenEvent(row.occurrence) },
            modifier = cardModifier,
            transformation = SurfaceTransformation(spec),
        )

        is ScheduleRow.HighTask -> {
            val task = row.task
            TaskCard(
                task = task,
                done = isDone(task),
                filled = true,
                details = when {
                    task.startDate < today -> taskDue(task, today, use24h)
                    task.allDay -> null
                    else -> Fmt.occurrenceTime(task, use24h)
                },
                onClick = { onOpenEvent(task) },
                onToggle = { onToggleTask(task) },
                modifier = cardModifier,
                transformation = SurfaceTransformation(spec),
            )
        }

        is ScheduleRow.PendingTasks ->
            PendingTasksCard(row.count, onOpenTasks, cardModifier, SurfaceTransformation(spec))

        ScheduleRow.NothingToday -> QuietText("Nothing planned today", Modifier.transformedRow(this, spec))

        ScheduleRow.Now -> NowLine(Modifier.transformedRow(this, spec))
    }
}

/** "Today" beside its date in a filled circle, as on the phone. */
@Composable
private fun TodayHeader(today: LocalDate) {
    val colors = MaterialTheme.colorScheme
    val label = dayHeader(today, today)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
            Text("${today.dayOfMonth}", color = colors.onPrimary, style = MaterialTheme.typography.labelMedium)
        }
        Text("Today")
    }
}

/** The current-time marker between today's started and upcoming events. */
@Composable
private fun NowLine(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        modifier.height(10.dp).semantics { contentDescription = "Now" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(color))
        Box(Modifier.size(10.dp).background(color, CircleShape))
    }
}
