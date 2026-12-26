package dev.lmnaide.calendar.wear.complications

import android.app.PendingIntent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import dev.lmnaide.calendar.wear.R
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.model.TaskSummary
import dev.lmnaide.calendar.wear.model.taskSummary
import dev.lmnaide.calendar.wear.pendingLink
import dev.lmnaide.calendar.wear.wearContainer
import java.time.LocalDate

/** How many tasks are overdue or due today, and the first of them. */
class NextTaskComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val container = applicationContext.wearContainer
        val state = container.wearSettings.state.value
        val summary = if (state.syncedAtMillis == 0L) {
            TaskSummary("Sync", "Not synced", null)
        } else {
            taskSummary(container.loadIndex(), LocalDate.now(), state.use24Hour)
        }
        return data(request.complicationType, summary, pendingLink(WearLink.Tasks))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        data(type, TaskSummary("3", "Water the plants", "3 tasks due"))

    private fun data(type: ComplicationType, summary: TaskSummary, tap: PendingIntent? = null): ComplicationData? {
        val description = plain(listOfNotNull(summary.title, summary.text).joinToString(", "))
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_task)).build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(summary.short), description)
                .setTitle(plain("Tasks"))
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(plain(summary.text), description)
                .setTitle(summary.title?.let(::plain))
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}
