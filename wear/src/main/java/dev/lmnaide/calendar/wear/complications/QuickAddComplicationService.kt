package dev.lmnaide.calendar.wear.complications

import android.app.PendingIntent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import dev.lmnaide.calendar.wear.R
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.pendingLink

/** Watch face shortcut that opens quick add straight into dictation. */
class QuickAddComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? =
        data(request.complicationType, pendingLink(WearLink.QuickAdd()))

    override fun getPreviewData(type: ComplicationType): ComplicationData? = data(type)

    private fun data(type: ComplicationType, tap: PendingIntent? = null): ComplicationData? {
        val description = plain("Quick add")
        val drawable = Icon.createWithResource(this, R.drawable.ic_add)
        val mono = MonochromaticImage.Builder(drawable).build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain("Add"), description)
                .setMonochromaticImage(mono)
                .setTapAction(tap)
                .build()
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(mono, description)
                .setTapAction(tap)
                .build()
            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                SmallImage.Builder(drawable, SmallImageType.ICON).build(),
                description,
            )
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}
