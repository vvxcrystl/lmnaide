package dev.lmnaide.calendar.wear

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import dev.lmnaide.calendar.wear.complications.NextEventComplicationService
import dev.lmnaide.calendar.wear.complications.NextTaskComplicationService
import dev.lmnaide.calendar.wear.tiles.NextEventTileService
import dev.lmnaide.calendar.wear.tiles.NextTasksTileService
import dev.lmnaide.calendar.wear.tiles.QuickAddTileService

/** Asks the system to redraw the tiles and complications after calendar data changes. */
object WearSurfacesRefresher {
    fun refreshAll(context: Context) {
        val tiles = TileService.getUpdater(context)
        tiles.requestUpdate(NextEventTileService::class.java)
        tiles.requestUpdate(NextTasksTileService::class.java)
        tiles.requestUpdate(QuickAddTileService::class.java)
        listOf(NextEventComplicationService::class.java, NextTaskComplicationService::class.java).forEach {
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll()
        }
    }
}
