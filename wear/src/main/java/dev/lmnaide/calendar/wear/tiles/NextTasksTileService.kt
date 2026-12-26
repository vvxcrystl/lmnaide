package dev.lmnaide.calendar.wear.tiles

import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_START
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_ALIGN_START
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_CENTER
import androidx.wear.protolayout.layout.box
import androidx.wear.protolayout.layout.column
import androidx.wear.protolayout.layout.row
import androidx.wear.protolayout.layout.spacer
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.card
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.border
import androidx.wear.protolayout.modifiers.clip
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.modifiers.padding
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import androidx.wear.tiles.timeInterval
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.model.nextTasks
import dev.lmnaide.calendar.wear.model.taskDue
import dev.lmnaide.calendar.wear.model.titleOrPlaceholder
import dev.lmnaide.calendar.wear.wearContainer
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** Wear OS's own breakpoint between small and large watches. */
private const val LARGE_SCREEN_DP = 225

/** The first few tasks that are overdue or coming up. */
class NextTasksTileService : Material3TileService(defaultColorScheme = TileColors) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val container = applicationContext.wearContainer
        val state = container.wearSettings.state.value
        if (state.syncedAtMillis == 0L) {
            return tile(timeline(timelineEntry(withSyncedTheme(state.themeName) {
                tasksTile { message("Not synced") }
            })))
        }
        val index = container.loadIndex()
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val count = if (deviceConfiguration.screenHeightDp >= LARGE_SCREEN_DP) 3 else 2
        fun layoutOn(date: LocalDate) = withSyncedTheme(state.themeName) {
            nextTasksLayout(nextTasks(index, date, count), date, state.use24Hour)
        }
        val midnight = tomorrow.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli().milliseconds
        return tile(
            timeline(
                timelineEntry(layoutOn(today), timeInterval(0.milliseconds, midnight)),
                // At midnight "Tomorrow" becomes "Today", and today's tasks become overdue.
                timelineEntry(layoutOn(tomorrow)),
            ),
            freshness = 1.hours,
        )
    }
}

private fun MaterialScope.tasksTile(main: MaterialScope.() -> LayoutElement) =
    tileLayout("Tasks", "Open", WearLink.Tasks, main)

internal fun MaterialScope.nextTasksLayout(tasks: List<Occurrence>, today: LocalDate, use24h: Boolean): LayoutElement =
    tasksTile {
        if (tasks.isEmpty()) return@tasksTile message("All done")
        val rows = tasks.flatMapIndexed { i, task ->
            listOfNotNull(spacer(height = dp(4f)).takeIf { i > 0 }, taskCard(task, today, use24h))
        }
        column(*rows.toTypedArray(), width = expand(), height = expand())
    }

private fun MaterialScope.taskCard(task: Occurrence, today: LocalDate, use24h: Boolean): LayoutElement {
    val title = task.event.titleOrPlaceholder
    val due = taskDue(task, today, use24h)
    return card(
        onClick = context.openApp(task.link()),
        modifier = LayoutModifier
            .background(colorScheme.surfaceContainer)
            .clip(shapes.large)
            .contentDescription(listOfNotNull(title, due, task.importanceLabel).joinToString(", ")),
        width = expand(),
        height = expand(),
        contentPadding = padding(horizontal = 12f, vertical = 0f),
    ) {
        row(
            box(
                spacer(width = dp(12f), height = dp(12f)),
                modifier = LayoutModifier.clip(6f).border(2f, task.color.argb),
            ),
            spacer(width = dp(8f)),
            column(
                text(
                    title.layoutString,
                    typography = Typography.LABEL_SMALL,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    alignment = TEXT_ALIGN_START,
                ),
                text(
                    due.layoutString,
                    typography = Typography.BODY_EXTRA_SMALL,
                    color = if (task.startDate < today) colorScheme.error else colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    alignment = TEXT_ALIGN_START,
                ),
                width = expand(),
                horizontalAlignment = HORIZONTAL_ALIGN_START,
            ),
            width = expand(),
            verticalAlignment = VERTICAL_ALIGN_CENTER,
        )
    }
}
