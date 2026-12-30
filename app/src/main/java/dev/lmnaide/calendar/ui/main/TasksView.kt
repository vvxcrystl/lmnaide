package dev.lmnaide.calendar.ui.main

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.data.SyncLimits
import dev.lmnaide.calendar.data.TaskListEntity
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.TaskList
import dev.lmnaide.calendar.domain.TaskListFilter
import dev.lmnaide.calendar.ui.common.AnimatedTaskCheck
import dev.lmnaide.calendar.ui.common.ConfirmDialog
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.ui.common.ImportanceDot
import dev.lmnaide.calendar.ui.common.Motion
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How long a ticked row stays in place, check filled and struck through, before it moves. */
private const val HOLD_MS = 650L

/** Every task from the visible calendars, organized by list tabs and due date. */
@Composable
fun TasksView(
    index: EventIndex,
    taskLists: List<TaskListEntity>,
    selectedFilter: TaskListFilter,
    onSelectFilter: (TaskListFilter) -> Unit,
    onCreateList: (String) -> Unit,
    onRenameList: (TaskListEntity, String) -> Unit,
    onDeleteList: (TaskListEntity) -> Unit,
    today: LocalDate,
    use24h: Boolean,
    onOpenTask: (Occurrence) -> Unit,
    onToggleTask: (Occurrence, Boolean) -> Unit,
) {
    // Fall back to Default if the selected custom list was deleted elsewhere.
    val activeFilter = when (selectedFilter) {
        is TaskListFilter.Custom -> if (taskLists.any { it.id == selectedFilter.listId }) selectedFilter else TaskListFilter.Default
        else -> selectedFilter
    }
    val selectedList = (activeFilter as? TaskListFilter.Custom)?.let { custom ->
        taskLists.firstOrNull { it.id == custom.listId }
    }
    val listTitle = when (activeFilter) {
        TaskListFilter.All -> "All tasks"
        TaskListFilter.Default -> "My Tasks"
        is TaskListFilter.Custom -> selectedList?.name ?: "My Tasks"
    }

    var newListOpen by remember { mutableStateOf(false) }
    var renameListOpen by remember { mutableStateOf(false) }
    var deleteListOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    // Null until the first list is built, so "Nothing to do" doesn't flash while it loads.
    val loaded by produceState<TaskList?>(null, index, today, activeFilter) {
        value = withContext(Dispatchers.Default) { index.tasks(today, activeFilter) }
    }
    // A tick saves at once, but the list holds still for a moment so the check and strike-through
    // show before the row moves. Keyed by activeFilter so tab switches reset cleanly.
    val ticked = remember(activeFilter) { mutableStateMapOf<String, Boolean>() }
    var held by remember(activeFilter) { mutableStateOf<TaskList?>(null) }
    var tickCount by remember(activeFilter) { mutableIntStateOf(0) }
    val resolver = LocalContext.current.contentResolver
    LaunchedEffect(activeFilter, tickCount) {
        if (tickCount == 0) return@LaunchedEffect
        delay(HOLD_MS)
        // Undo or sync may have changed the saved state while the animation was playing.
        ticked.clear()
        held = null
    }
    var showCompleted by rememberSaveable(activeFilter.toString()) { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val overdueColor = MaterialTheme.colorScheme.error
    val dateColor = MaterialTheme.colorScheme.primary

    Column(Modifier.fillMaxSize()) {
        TaskListTabBar(
            taskLists = taskLists,
            selected = activeFilter,
            onSelect = onSelectFilter,
            onNewList = { newListOpen = true },
        )

        val tasks = held ?: loaded ?: return@Column
        fun isDone(task: Occurrence) = ticked[task.key] ?: task.completed
        val toggle: (Occurrence) -> Unit = { task ->
            val wasDone = isDone(task)
            if (!wasDone && Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f) {
                held = tasks
                ticked[task.key] = true
                tickCount++
            } else {
                ticked.clear()
                held = null
            }
            haptics.performHapticFeedback(if (wasDone) HapticFeedbackType.ToggleOff else HapticFeedbackType.Confirm)
            onToggleTask(task, !wasDone)
        }

        val todayOpen = tasks.upcoming.firstOrNull { it.first == today }?.second.orEmpty()
        val todayCompleted = tasks.completed.filter { it.startDate == today }
        val todayTotal = todayOpen.size + todayCompleted.size
        val todayDone = todayOpen.count(::isDone) + todayCompleted.count(::isDone)
        val allDoneToday = todayOpen.isEmpty() && todayDone > 0
        val cardColor = MaterialTheme.colorScheme.surfaceContainerLow

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = 12.dp,
                bottom = 96.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
        ) {
            item(key = "card_header") {
                Surface(
                    color = cardColor,
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                    ) {
                        Text(
                            listTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (selectedList != null) {
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "List options")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Rename list") },
                                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            renameListOpen = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete list") },
                                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            deleteListOpen = true
                                        },
                                    )
                                }
                            }
                        } else {
                            Spacer(Modifier.height(40.dp))
                        }
                    }
                }
            }

            if (tasks.overdue.isEmpty() && tasks.upcoming.isEmpty() && !allDoneToday) {
                item(key = "empty") {
                    Surface(
                        color = cardColor,
                        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("Nothing to do", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Tasks you add show up here",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                section("overdue", "Overdue", overdueColor, cardColor, tasks.overdue) { task ->
                    TaskRow(task, isDone(task), today, showDate = true, use24h, cardColor, onOpenTask, toggle, slide())
                }
                if (allDoneToday) {
                    header("d$today", "Today", dateColor, cardColor, "$todayDone of $todayTotal done")
                    item(key = "allDone") { AllDoneRow(cardColor, slide()) }
                }
                tasks.upcoming.forEach { (date, dayTasks) ->
                    val progress = "$todayDone of $todayTotal done".takeIf { date == today && todayDone > 0 }
                    section("d$date", dayTitle(date, today), dateColor, cardColor, dayTasks, progress) { task ->
                        TaskRow(task, isDone(task), today, showDate = false, use24h, cardColor, onOpenTask, toggle, slide())
                    }
                }
                item(key = "card_footer") {
                    Surface(
                        color = cardColor,
                        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
                        modifier = Modifier.fillMaxWidth().height(12.dp),
                    ) {}
                }
            }

            if (tasks.completed.isNotEmpty()) {
                item(key = "completed_spacer") { Spacer(Modifier.height(12.dp)) }
                item(key = "completed") {
                    CompletedHeader(
                        count = tasks.completed.size,
                        expanded = showCompleted,
                        cardColor = cardColor,
                        modifier = slide(),
                    ) { showCompleted = !showCompleted }
                }
                if (showCompleted) {
                    items(tasks.completed, key = { it.key }) { task ->
                        TaskRow(task, isDone(task), today, showDate = true, use24h, cardColor, onOpenTask, toggle, slide())
                    }
                    item(key = "completed_footer") {
                        Surface(
                            color = cardColor,
                            shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
                            modifier = Modifier.fillMaxWidth().height(12.dp),
                        ) {}
                    }
                }
            }
        }
    }

    if (newListOpen) {
        TaskListNameDialog(
            title = "New list",
            initialName = "",
            confirmLabel = "Create",
            onConfirm = {
                newListOpen = false
                onCreateList(it)
            },
            onDismiss = { newListOpen = false },
        )
    }
    if (renameListOpen && selectedList != null) {
        TaskListNameDialog(
            title = "Rename list",
            initialName = selectedList.name,
            confirmLabel = "Save",
            onConfirm = {
                renameListOpen = false
                onRenameList(selectedList, it)
            },
            onDismiss = { renameListOpen = false },
        )
    }
    if (deleteListOpen && selectedList != null) {
        ConfirmDialog(
            title = "Delete list?",
            text = "Tasks in “${selectedList.name}” will move to My Tasks.",
            confirmLabel = "Delete",
            onConfirm = {
                deleteListOpen = false
                onDeleteList(selectedList)
            },
            onDismiss = { deleteListOpen = false },
        )
    }
}

@Composable
private fun TaskListTabBar(
    taskLists: List<TaskListEntity>,
    selected: TaskListFilter,
    onSelect: (TaskListFilter) -> Unit,
    onNewList: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TaskListTab(
                label = "All",
                selected = selected == TaskListFilter.All,
                onClick = { onSelect(TaskListFilter.All) },
            )
            TaskListTab(
                label = "My Tasks",
                selected = selected == TaskListFilter.Default,
                onClick = { onSelect(TaskListFilter.Default) },
            )
            taskLists.forEach { list ->
                TaskListTab(
                    label = list.name,
                    selected = selected == TaskListFilter.Custom(list.id),
                    onClick = { onSelect(TaskListFilter.Custom(list.id)) },
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onNewList)
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "New list",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

@Composable
private fun TaskListTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.heightIn(min = 41.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .width(36.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                .background(if (selected) colors.primary else Color.Transparent),
        )
    }
}

@Composable
private fun TaskListNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val valid = SyncLimits.validTaskList(name.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(SyncLimits.TASK_LIST_NAME) },
                label = { Text("List name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }, enabled = valid) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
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
    cardColor: Color,
    tasks: List<Occurrence>,
    trailing: String? = null,
    row: @Composable LazyItemScope.(Occurrence) -> Unit,
) {
    if (tasks.isEmpty()) return
    header(key, title, color, cardColor, trailing)
    items(tasks, key = { it.key }) { row(it) }
}

private fun LazyListScope.header(key: String, title: String, color: Color, cardColor: Color, trailing: String? = null) {
    item(key = "h$key") {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = slide()
                .fillMaxWidth()
                .background(cardColor)
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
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
private fun AllDoneRow(cardColor: Color, modifier: Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(cardColor)
            .heightIn(min = 56.dp)
            .padding(start = 20.dp, end = 20.dp),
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
private fun CompletedHeader(
    count: Int,
    expanded: Boolean,
    cardColor: Color,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val arrowRotation by animateFloatAsState(if (expanded) 180f else 0f, Motion.move(), label = "completed arrow")
    val shape = if (expanded) {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    } else {
        RoundedCornerShape(16.dp)
    }
    Surface(
        color = cardColor,
        shape = shape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (expanded) "Hide completed tasks" else "Show completed tasks",
                    onClick = onToggle,
                )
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
    cardColor: Color,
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
            .background(cardColor)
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
        task.event.importance?.let { ImportanceDot(it, cardColor, Modifier.padding(start = 12.dp), size = 12.dp) }
    }
}
