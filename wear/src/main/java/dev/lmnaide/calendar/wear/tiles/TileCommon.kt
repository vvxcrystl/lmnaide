package dev.lmnaide.calendar.wear.tiles

import android.content.ComponentName
import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_ALIGN_CENTER
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.wear.EXTRA_EVENT_ID
import dev.lmnaide.calendar.wear.EXTRA_INSTANCE_ID
import dev.lmnaide.calendar.wear.EXTRA_OPEN_QUICK_ADD
import dev.lmnaide.calendar.wear.EXTRA_OPEN_SCHEDULE
import dev.lmnaide.calendar.wear.EXTRA_OPEN_TASKS
import dev.lmnaide.calendar.wear.EXTRA_QUICK_ADD_TEXT
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.WearMainActivity
import dev.lmnaide.calendar.wear.ui.theme.contentColor
import dev.lmnaide.calendar.wear.ui.theme.namedColorScheme

/** The GM3 dark baseline, for watches without dynamic color. Matches `ui/theme/Theme.kt`. */
internal val TileColors = ColorScheme(
    primary = 0xFFA8C7FA.argb,
    primaryDim = 0xFF7CACF8.argb,
    primaryContainer = 0xFF0842A0.argb,
    onPrimary = 0xFF062E6F.argb,
    onPrimaryContainer = 0xFFD3E3FD.argb,
    surfaceContainerLow = 0xFF1B1B1B.argb,
    surfaceContainer = 0xFF1E1F20.argb,
    surfaceContainerHigh = 0xFF282A2C.argb,
    onSurface = 0xFFE3E3E3.argb,
    onSurfaceVariant = 0xFFC4C7C5.argb,
    outline = 0xFF8E918F.argb,
    outlineVariant = 0xFF444746.argb,
    background = 0xFF000000.argb,
    onBackground = 0xFFE3E3E3.argb,
    error = 0xFFF2B8B5.argb,
)

/** Re-scopes [block] with the phone's synced named theme when one is chosen; leaves Material You as is. */
internal fun MaterialScope.withSyncedTheme(
    themeName: String,
    block: MaterialScope.() -> LayoutElement,
): LayoutElement {
    val named = namedColorScheme(themeName) ?: return block()
    val tileScheme = ColorScheme(
        primary = named.primary.toArgb().argb,
        primaryDim = named.primaryDim.toArgb().argb,
        primaryContainer = named.primaryContainer.toArgb().argb,
        onPrimary = named.onPrimary.toArgb().argb,
        onPrimaryContainer = named.onPrimaryContainer.toArgb().argb,
        secondary = named.secondary.toArgb().argb,
        secondaryDim = named.secondaryDim.toArgb().argb,
        secondaryContainer = named.secondaryContainer.toArgb().argb,
        onSecondary = named.onSecondary.toArgb().argb,
        onSecondaryContainer = named.onSecondaryContainer.toArgb().argb,
        tertiary = named.tertiary.toArgb().argb,
        tertiaryDim = named.tertiaryDim.toArgb().argb,
        tertiaryContainer = named.tertiaryContainer.toArgb().argb,
        onTertiary = named.onTertiary.toArgb().argb,
        onTertiaryContainer = named.onTertiaryContainer.toArgb().argb,
        surfaceContainerLow = named.surfaceContainerLow.toArgb().argb,
        surfaceContainer = named.surfaceContainer.toArgb().argb,
        surfaceContainerHigh = named.surfaceContainerHigh.toArgb().argb,
        onSurface = named.onSurface.toArgb().argb,
        onSurfaceVariant = named.onSurfaceVariant.toArgb().argb,
        outline = named.outline.toArgb().argb,
        outlineVariant = named.outlineVariant.toArgb().argb,
        background = named.background.toArgb().argb,
        onBackground = named.onBackground.toArgb().argb,
        error = named.error.toArgb().argb,
    )
    return materialScope(
        context = context,
        deviceConfiguration = deviceConfiguration,
        allowDynamicTheme = false,
        defaultColorScheme = tileScheme,
        layout = block,
    )
}

/** Black or white text for an event's own color. */
internal fun contentColorOn(argb: Int): Int = Color(argb).contentColor().toArgb()

internal fun Occurrence.link() = WearLink.Event(event.id, instanceId)

internal fun Context.openApp(link: WearLink): Clickable {
    val extras: Map<String, ActionBuilders.AndroidExtra> = when (link) {
        is WearLink.Event -> mapOf(
            EXTRA_EVENT_ID to ActionBuilders.longExtra(link.eventId),
            EXTRA_INSTANCE_ID to ActionBuilders.longExtra(link.instanceId),
        )
        WearLink.Tasks -> mapOf(EXTRA_OPEN_TASKS to ActionBuilders.booleanExtra(true))
        WearLink.Schedule -> mapOf(EXTRA_OPEN_SCHEDULE to ActionBuilders.booleanExtra(true))
        is WearLink.QuickAdd -> buildMap {
            put(EXTRA_OPEN_QUICK_ADD, ActionBuilders.booleanExtra(true))
            link.initialText?.let { put(EXTRA_QUICK_ADD_TEXT, ActionBuilders.stringExtra(it)) }
        }
    }
    return clickable(
        action = ActionBuilders.launchAction(ComponentName(this, WearMainActivity::class.java), extras),
        id = link.toString(),
    )
}

/** What a tile reads out for an item's importance, or null when it has none. */
internal val Occurrence.importanceLabel: String?
    get() = event.importance?.let { "${it.label} importance" }

/** A title, the content, and a button along the bottom edge that opens the app. */
internal fun MaterialScope.tileLayout(
    title: String,
    button: String,
    link: WearLink,
    main: MaterialScope.() -> LayoutElement,
): LayoutElement = primaryLayout(
    titleSlot = { text(title.layoutString) },
    mainSlot = main,
    bottomSlot = {
        textEdgeButton(onClick = context.openApp(link), labelContent = { text(button.layoutString) })
    },
)

/** One centered line in place of content, like "Nothing planned". */
internal fun MaterialScope.message(message: String): LayoutElement = text(
    message.layoutString,
    typography = Typography.TITLE_MEDIUM,
    color = colorScheme.onSurface,
    maxLines = 2,
    alignment = TEXT_ALIGN_CENTER,
)
