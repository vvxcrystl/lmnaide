package dev.lmnaide.calendar.wear.tiles

import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_ALIGN_CENTER
import androidx.wear.protolayout.layout.box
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
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.wearContainer

/** One-tap tile for adding a new event or task by voice or keyboard. */
class QuickAddTileService : Material3TileService(defaultColorScheme = TileColors) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val themeName = applicationContext.wearContainer.wearSettings.state.value.themeName
        return tile(timeline(timelineEntry(withSyncedTheme(themeName) { quickAddLayout() })))
    }
}

internal fun MaterialScope.quickAddLayout(): LayoutElement = primaryLayout(
    titleSlot = {
        text(
            "Quick add".layoutString,
            typography = Typography.TITLE_SMALL,
            color = colorScheme.primary,
            maxLines = 1,
            alignment = TEXT_ALIGN_CENTER,
        )
    },
    mainSlot = {
        box(
            text(
                "+".layoutString,
                typography = Typography.DISPLAY_MEDIUM,
                color = colorScheme.onPrimary,
                maxLines = 1,
                alignment = TEXT_ALIGN_CENTER,
            ),
            width = dp(76f),
            height = dp(76f),
            modifier = LayoutModifier
                .background(colorScheme.primary)
                .clip(shapes.full)
                .clickable(context.openApp(WearLink.QuickAdd()))
                .contentDescription("Quick add"),
        )
    },
    bottomSlot = {
        box(
            text(
                "Calendar".layoutString,
                typography = Typography.LABEL_SMALL,
                color = colorScheme.onSurface,
                maxLines = 1,
            ),
            width = wrap(),
            height = wrap(),
            modifier = LayoutModifier
                .background(colorScheme.surfaceContainerHigh)
                .clip(shapes.full)
                .clickable(context.openApp(WearLink.Schedule))
                .padding(horizontal = 18f, vertical = 9f)
                .contentDescription("Calendar"),
        )
    },
)
