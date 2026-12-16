package dev.lmnaide.calendar.ui.main

import androidx.compose.animation.core.animateFloatAsState
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.delay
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

/** How long a ticked row stays in place, check filled and struck through, before it moves. */
private const val HOLD_MS = 650L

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
    // A tick saves at once, but the list holds still for a moment so the check and strike-through
    // show before the row moves. Each tick restarts the wait, so ticking several in a row moves them together.
    val ticked = remember { mutableStateMapOf<String, Boolean>() }
    var held by remember { mutableStateOf<TaskList?>(null) }
    var tickCount by remember { mutableIntStateOf(0) }
    val holdMs = if (animationsOn()) HOLD_MS else 0L
    LaunchedEffect(tickCount) {
        if (tickCount == 0) return@LaunchedEffect
        delay(holdMs)
        held = null
    }
    // Drop a tick's override once the saved list shows it, so a slow save never flashes the old state.
    LaunchedEffect(loaded, held) {
        val saved = loaded
        if (held != null || saved == null) return@LaunchedEffect
        ticked.keys.filter { key -> saved.find(key)?.let { it.completed == ticked[key] } ?: true }.forEach(ticked::remove)
    }
    val tasks = held ?: loaded ?: return
    var showCompleted by rememberSaveable { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val overdueColor = MaterialTheme.colorScheme.error
    val dateColor = MaterialTheme.colorScheme.primary

    fun isDone(task: Occurrence) = ticked[task.key] ?: task.completed
    val toggle: (Occurrence) -> Unit = { task ->
        val wasDone = isDone(task)
        if (held == null) held = tasks
        ticked[task.key] = !wasDone
        tickCount++
        haptics.performHapticFeedback(if (wasDone) HapticFeedbackType.ToggleOff else HapticFeedbackType.Confirm)
        onToggleTask(task.withCompleted(wasDone))
    }

    val todayOpen = tasks.upcoming.firstOrNull { it.first == today }?.second.orEmpty()
    val todayCompleted = tasks.completed.filter { it.startDate == today }
    val todayTotal = todayOpen.size + todayCompleted.size
    val todayDone = todayOpen.count(::isDone) + todayCompleted.count(::isDone)
    val allDoneToday = todayOpen.isEmpty() && todayDone > 0

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
    ) {
        if (tasks.overdue.isEmpty() && tasks.upcoming.isEmpty() && !allDoneToday) {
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
            TaskRow(task, isDone(task), today, showDate = true, use24h, onOpenTask, toggle, slide())
        }
        if (allDoneToday) {
            header("d$today", "Today", dateColor, "$todayDone of $todayTotal done")
            item(key = "allDone") { AllDoneRow(slide()) }
        }
        tasks.upcoming.forEach { (date, dayTasks) ->
            val progress = "$todayDone of $todayTotal done".takeIf { date == today && todayDone > 0 }
            section("d$date", dayTitle(date, today), dateColor, dayTasks, progress) { task ->
                TaskRow(task, isDone(task), today, showDate = false, use24h, onOpenTask, toggle, slide())
            }
        }
        if (tasks.completed.isNotEmpty()) {
            item(key = "completed") {
                CompletedHeader(tasks.completed.size, showCompleted, slide()) { showCompleted = !showCompleted }
            }
            if (showCompleted) {
                items(tasks.completed, key = { it.key }) { task ->
                    TaskRow(task, isDone(task), today, showDate = true, use24h, onOpenTask, toggle, slide())
                }
            }
        }
    }
}

private fun TaskList.find(key: String): Occurrence? =
    overdue.find { it.key == key }
        ?: upcoming.firstNotNullOfOrNull { (_, day) -> day.find { it.key == key } }
        ?: completed.find { it.key == key }

/** This occurrence as if its done state were [done], so the toggle flips it the right way while a tick is held. */
private fun Occurrence.withCompleted(done: Boolean): Occurrence {
    if (completed == done) return this
    val day = startDate.toEpochDay()
    val completions = if (done) event.completions + day else event.completions - day
    return copy(event = event.copy(completions = completions))
}

/** False when system animations are turned off, so ticked rows move at once. */
@Composable
private fun animationsOn(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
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
    trailing: String? = null,
    row: @Composable LazyItemScope.(Occurrence) -> Unit,
) {
    if (tasks.isEmpty()) return
    header(key, title, color, trailing)
    items(tasks, key = { it.key }) { row(it) }
}

private fun LazyListScope.header(key: String, title: String, color: Color, trailing: String? = null) {
    item(key = "h$key") {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = slide().fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = color, modifier = Modifier.weight(1f))
            if (trailing != null) {
                Text(trailing, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Takes the place of today's tasks once they're all ticked. */
@Composable
private fun AllDoneRow(modifier: Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 20.dp),
    ) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Text(
            "All done for today",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 20.dp),
        )
    }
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
 * The date shows only where the section doesn't already say it. Ticking pops the check and draws
 * the strike-through across the title.
 */
@Composable
private fun TaskRow(
    task: Occurrence,
    done: Boolean,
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
    val titleColor by animateColorAsState(if (done) colors.onSurfaceVariant else colors.onSurface, Motion.move(), label = "task title")
    val strike by animateFloatAsState(if (done) 1f else 0f, Motion.move(), label = "task strike")
    var titleLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onOpen(task) }
            .padding(start = 8.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
    ) {
        IconButton(
            onClick = { onToggle(task) },
            modifier = Modifier.semantics { stateDescription = if (done) "Completed" else "Not completed" },
        ) {
            AnimatedTaskCheck(done, Color(task.color), size = 24.dp)
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            val style = MaterialTheme.typography.bodyLarge
            Text(
                task.event.title.ifBlank { "(No title)" },
                style = style,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { titleLayout = it },
                modifier = Modifier.drawWithContent {
                    drawContent()
                    val layout = titleLayout ?: return@drawWithContent
                    if (strike <= 0f) return@drawWithContent
                    // Each line is struck from its start, growing with the tick.
                    val lift = style.fontSize.toPx() * 0.3f
                    for (line in 0 until layout.lineCount) {
                        val left = layout.getLineLeft(line)
                        val right = layout.getLineRight(line)
                        val y = layout.getLineBaseline(line) - lift
                        drawLine(titleColor, Offset(left, y), Offset(left + (right - left) * strike, y), strokeWidth = 1.5.dp.toPx())
                    }
                },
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
