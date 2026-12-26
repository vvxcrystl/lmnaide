package dev.lmnaide.calendar.wear.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.SwitchButtonDefaults
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.lmnaide.calendar.wear.WearAppContainer
import dev.lmnaide.calendar.wear.WearSyncState
import dev.lmnaide.calendar.wear.ui.theme.contentColor
import kotlinx.coroutines.launch

/** Shows and hides calendars, here and on the phone. */
@Composable
fun CalendarsScreen(container: WearAppContainer, sync: WearSyncState, onSync: () -> Unit) {
    val calendars by container.repository.calendars.collectAsStateWithLifecycle(emptyList())
    val now by rememberNow()
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val colors = MaterialTheme.colorScheme

    ScreenScaffold(
        scrollState = listState,
        edgeButton = {
            EdgeButton(onClick = onSync, enabled = !sync.syncing) { Text(if (sync.syncing) "Syncing" else "Sync") }
        },
    ) { padding ->
        TransformingLazyColumn(state = listState, contentPadding = padding) {
            item(key = "header") {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                ) { Text("Calendars") }
            }
            items(calendars, key = { it.id }) { calendar ->
                val color = Color(calendar.color)
                SwitchButton(
                    checked = calendar.visible,
                    onCheckedChange = { visible ->
                        container.appScope.launch { container.wearSync.toggleCalendarVisibility(calendar, visible) }
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = SwitchButtonDefaults.switchButtonColors(
                        checkedContainerColor = colors.surfaceContainer,
                        checkedContentColor = colors.onSurface,
                        checkedThumbColor = color.contentColor(),
                        checkedThumbIconColor = color,
                        checkedTrackColor = color,
                        checkedTrackBorderColor = color,
                        uncheckedThumbColor = color,
                    ),
                ) { Text(calendar.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            item(key = "status") { SyncStatus(sync, now, Modifier.transformedRow(this, spec)) }
        }
    }
}
