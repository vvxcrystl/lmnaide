package dev.lmnaide.calendar.wear.tiles

import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_ALIGN_CENTER
import androidx.wear.protolayout.layout.box
import androidx.wear.protolayout.layout.column
import androidx.wear.protolayout.layout.spacer
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.clip
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.modifiers.padding
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import androidx.wear.tiles.timeInterval
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.model.dayName
import dev.lmnaide.calendar.wear.model.nextEventSlots
import dev.lmnaide.calendar.wear.model.titleOrPlaceholder
import dev.lmnaide.calendar.wear.model.upcomingEvents
import dev.lmnaide.calendar.wear.wearContainer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** The event that's on now or coming up next, styled cleanly on black with a primary header and pill button. */
class NextEventTileService : Material3TileService(defaultColorScheme = TileColors) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val container = applicationContext.wearContainer
        val state = container.wearSettings.state.value
        if (state.syncedAtMillis == 0L) {
            return tile(timeline(timelineEntry(withSyncedTheme(state.themeName) {
                nextEventFrame("Next event") { message("Not synced") }
            })))
        }
        val now = LocalDateTime.now()
        val entries = nextEventSlots(upcomingEvents(container.loadIndex(), now.toLocalDate()), now).map { slot ->
            timelineEntry(
                layout = withSyncedTheme(state.themeName) {
                    nextEventLayout(slot.event, slot.from.toLocalDate(), state.use24Hour)
                },
                validity = slot.until?.let { timeInterval(slot.from.sinceEpoch(), it.sinceEpoch()) },
            )
        }
        return tile(timeline(*entries.toTypedArray()), freshness = 1.hours)
    }
}

private fun LocalDateTime.sinceEpoch() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli().milliseconds

private fun MaterialScope.nextEventFrame(header: String, main: MaterialScope.() -> LayoutElement) = primaryLayout(
    titleSlot = {
        text(
            header.layoutString,
            typography = Typography.TITLE_SMALL,
            color = colorScheme.primary,
            maxLines = 1,
            alignment = TEXT_ALIGN_CENTER,
        )
    },
    mainSlot = main,
    bottomSlot = {
        box(
            text(
                "Calendar".layoutString,
                typography = Typography.LABEL_SMALL,
                color = colorScheme.onPrimary,
                maxLines = 1,
            ),
            width = wrap(),
            height = wrap(),
            modifier = LayoutModifier
                .background(colorScheme.primary)
                .clip(shapes.full)
                .clickable(context.openApp(WearLink.Schedule))
                .padding(horizontal = 18f, vertical = 9f)
                .contentDescription("Calendar"),
        )
    },
)

internal fun MaterialScope.nextEventLayout(event: Occurrence?, today: LocalDate, use24h: Boolean): LayoutElement {
    if (event == null) return nextEventFrame("Next event") { message("Nothing planned") }
    val date = maxOf(event.startDate, today)
    val day = dayName(date, today)
    val whenLabel = if (event.allDay) "$day, all day" else "$day, ${Fmt.time(event.start.toLocalTime(), use24h)}"
    val title = event.event.titleOrPlaceholder
    val location = event.event.location
    val lines = buildList {
        add(
            text(
                title.layoutString,
                typography = Typography.TITLE_LARGE,
                color = colorScheme.onSurface,
                maxLines = 2,
                alignment = TEXT_ALIGN_CENTER,
            ),
        )
        if (location.isNotBlank()) {
            add(spacer(height = dp(4f)))
            add(
                text(
                    location.layoutString,
                    typography = Typography.BODY_SMALL,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    alignment = TEXT_ALIGN_CENTER,
                ),
            )
        }
    }
    return nextEventFrame(whenLabel) {
        box(
            column(*lines.toTypedArray(), width = expand(), horizontalAlignment = HORIZONTAL_ALIGN_CENTER),
            width = expand(),
            modifier = LayoutModifier
                .clickable(context.openApp(event.link()))
                .padding(horizontal = 12f, vertical = 6f)
                .contentDescription(
                    listOfNotNull(whenLabel, title, location.ifBlank { null }, event.importanceLabel).joinToString(", "),
                ),
        )
    }
}
