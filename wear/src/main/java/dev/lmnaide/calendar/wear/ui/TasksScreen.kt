package dev.lmnaide.calendar.wear.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ChildButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.TaskList
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.model.dayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Every task from the visible calendars, by due date, with recently completed ones folded away. */
@Composable
fun TasksScreen(
    index: EventIndex?,
    use24h: Boolean,
    onOpenTask: (Occurrence) -> Unit,
    onSetTaskCompleted: (Occurrence, Boolean) -> Unit,
) {
    val now by rememberNow()
    val today = now.toLocalDate()
    // Null until the first list is built, so "No tasks" doesn't flash while it loads.
    val loaded by produceState<TaskList?>(null, index, today) {
        if (index != null) value = withContext(Dispatchers.Default) { index.tasks(today) }
    }
    val hold = rememberTickHold<TaskList>()
    var showCompleted by rememberSaveable { mutableStateOf(false) }
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val colors = MaterialTheme.colorScheme

    ScreenScaffold(scrollState = listState) { padding ->
        val tasks = hold.held ?: loaded ?: return@ScreenScaffold

        val toggle: (Occurrence) -> Unit = { onSetTaskCompleted(it, hold.toggle(it, tasks)) }

        val todayOpen = tasks.upcoming.firstOrNull { it.first == today }?.second.orEmpty()
        val todayCompleted = tasks.completed.filter { it.startDate == today }
        val todayTotal = todayOpen.size + todayCompleted.size
        val todayDone = (todayOpen + todayCompleted).count(hold::isDone)
        val allDoneToday = todayOpen.isEmpty() && todayDone > 0

        TransformingLazyColumn(state = listState, contentPadding = padding) {
            fun rows(list: List<Occurrence>, showDate: Boolean) = items(list, key = { it.key }) { task ->
                TaskRow(task, hold.isDone(task), today, showDate, use24h, spec, onOpenTask, toggle)
            }

            if (tasks.overdue.isEmpty() && tasks.upcoming.isEmpty() && !allDoneToday) {
                item(key = "empty") { QuietText("No tasks", Modifier.transformedRow(this, spec)) }
            }
            if (tasks.overdue.isNotEmpty()) {
                header("Overdue", colors.error, spec)
                rows(tasks.overdue, showDate = true)
            }
            if (allDoneToday) {
                header("Today", colors.primary, spec)
                item(key = "all done") { AllDoneRow(Modifier.transformedRow(this, spec)) }
            }
            tasks.upcoming.forEach { (date, dayTasks) ->
                val progress = "$todayDone of $todayTotal done".takeIf { date == today && todayDone > 0 }
                header(dayName(date, today), colors.primary, spec, progress)
                rows(dayTasks, showDate = false)
            }
            if (tasks.completed.isNotEmpty()) {
                item(key = "completed") {
                    CompletedButton(tasks.completed.size, showCompleted, spec) { showCompleted = !showCompleted }
                }
                if (showCompleted) rows(tasks.completed, showDate = true)
            }
        }
    }
}

private fun TransformingLazyColumnScope.header(
    title: String,
    color: Color,
    spec: TransformationSpec,
    detail: String? = null,
) = item(key = "header $title") {
    ListHeader(
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        contentColor = color,
        transformation = SurfaceTransformation(spec),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TransformingLazyColumnItemScope.TaskRow(
    task: Occurrence,
    done: Boolean,
    today: LocalDate,
    showDate: Boolean,
    use24h: Boolean,
    spec: TransformationSpec,
    onOpen: (Occurrence) -> Unit,
    onToggle: (Occurrence) -> Unit,
) {
    val details = listOfNotNull(
        Fmt.dayMedium(task.startDate, today).takeIf { showDate },
        Fmt.time(task.start.toLocalTime(), use24h).takeIf { !task.allDay },
        Fmt.recurrence(task.event.recurrence, task.startDate).takeIf { task.event.recurrence != Recurrence.NONE },
    ).joinToString(", ")
    TaskCard(
        task = task,
        done = done,
        filled = false,
        details = details,
        onClick = { onOpen(task) },
        onToggle = { onToggle(task) },
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem(),
        transformation = SurfaceTransformation(spec),
    )
}

/** Takes the place of today's tasks once they're all ticked. */
@Composable
private fun AllDoneRow(modifier: Modifier) {
    IconRow(
        modifier,
        icon = { Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
    ) { Text("All done for today", style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun TransformingLazyColumnItemScope.CompletedButton(
    count: Int,
    expanded: Boolean,
    spec: TransformationSpec,
    onClick: () -> Unit,
) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "completed arrow")
    ChildButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .transformedHeight(this, spec)
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        transformation = SurfaceTransformation(spec),
        icon = {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(24.dp).rotate(rotation))
        },
    ) { Text("Completed ($count)") }
}
