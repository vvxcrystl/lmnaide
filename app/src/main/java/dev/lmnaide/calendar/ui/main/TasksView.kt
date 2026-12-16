package dev.lmnaide.calendar.ui.main

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.TaskList
import dev.lmnaide.calendar.ui.common.AnimatedTaskCheck
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.ui.common.ImportanceDot
import dev.lmnaide.calendar.ui.common.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Every task from the visible calendars, by due date, with the recently completed ones folded away below. */
@Composable
fun TasksView(
    index: EventIndex,
    today: LocalDate,
    use24h: Boolean,
    onOpenTask: (Occurrence) -> Unit,
    onToggleTask: (Occurrence) -> Unit,
) {
    // Null until the first list is built, so "Nothing to do" doesn't flash while it loads.
    val loaded by produceState<TaskList?>(null, index, today) {
        value = withContext(Dispatchers.Default) { index.tasks(today) }
    }
    val tasks = loaded ?: return
    var showCompleted by rememberSaveable { mutableStateOf(false) }
    val overdueColor = MaterialTheme.colorScheme.error
    val dateColor = MaterialTheme.colorScheme.primary

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
    ) {
        if (tasks.overdue.isEmpty() && tasks.upcoming.isEmpty()) {
            item(key = "empty") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Nothing to do", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Tasks you add show up here",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        section("overdue", "Overdue", overdueColor, tasks.overdue) { task ->
            TaskRow(task, today, showDate = true, use24h, onOpenTask, onToggleTask, slide())
        }
        tasks.upcoming.forEach { (date, dayTasks) ->
            section("d$date", dayTitle(date, today), dateColor, dayTasks) { task ->
                TaskRow(task, today, showDate = false, use24h, onOpenTask, onToggleTask, slide())
            }
        }
        if (tasks.completed.isNotEmpty()) {
            item(key = "completed") {
                CompletedHeader(tasks.completed.size, showCompleted, slide()) { showCompleted = !showCompleted }
            }
            if (showCompleted) {
                items(tasks.completed, key = { it.key }) { task ->
                    TaskRow(task, today, showDate = true, use24h, onOpenTask, onToggleTask, slide())
                }
            }
        }
    }
}

/** Rows slide into place when a tick moves a task to another section. */
private fun LazyItemScope.slide(): Modifier =
    Modifier.animateItem(fadeInSpec = Motion.enter(), placementSpec = Motion.move(), fadeOutSpec = Motion.exit())

private fun dayTitle(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    else -> Fmt.dayMedium(date, today)
}

private fun LazyListScope.section(
    key: String,
    title: String,
    color: Color,
    tasks: List<Occurrence>,
    row: @Composable LazyItemScope.(Occurrence) -> Unit,
) {
    if (tasks.isEmpty()) return
    item(key = "h$key") {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = color,
            modifier = slide().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
        )
    }
    items(tasks, key = { it.key }) { row(it) }
}

@Composable
private fun CompletedHeader(count: Int, expanded: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val arrowRotation by animateFloatAsState(if (expanded) 180f else 0f, Motion.move(), label = "completed arrow")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = if (expanded) "Hide completed tasks" else "Show completed tasks", onClick = onToggle)
            .padding(horizontal = 20.dp),
    ) {
        Text(
            "Completed ($count)",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(arrowRotation),
        )
    }
}

/**
 * One task: a check circle in its color that ticks it off in place, the title, and when it's due.
 * The date shows only where the section doesn't already say it.
 */
@Composable
private fun TaskRow(
    task: Occurrence,
    today: LocalDate,
    showDate: Boolean,
    use24h: Boolean,
    onOpen: (Occurrence) -> Unit,
    onToggle: (Occurrence) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val details = listOfNotNull(
        Fmt.dayMedium(task.startDate, today).takeIf { showDate },
        Fmt.time(task.start.toLocalTime(), use24h).takeIf { !task.allDay },
        Fmt.recurrence(task.event.recurrence, task.event.localStart().toLocalDate()).takeIf { task.event.recurrence != Recurrence.NONE },
    ).joinToString(", ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onOpen(task) }
            .padding(start = 8.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
    ) {
        IconButton(onClick = { onToggle(task) }) {
            AnimatedTaskCheck(task.completed, Color(task.color), size = 24.dp)
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(
                task.event.title.ifBlank { "(No title)" },
                style = MaterialTheme.typography.bodyLarge,
                color = if (task.completed) colors.onSurfaceVariant else colors.onSurface,
                textDecoration = if (task.completed) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        task.event.importance?.let { ImportanceDot(it, colors.surface, Modifier.padding(start = 12.dp), size = 12.dp) }
    }
}
