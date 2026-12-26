package dev.lmnaide.calendar.wear.complications

import android.app.PendingIntent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataTimeline
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingTimelineComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.TimeInterval
import androidx.wear.watchface.complications.datasource.TimelineEntry
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.wear.R
import dev.lmnaide.calendar.wear.WearLink
import dev.lmnaide.calendar.wear.model.complicationSlots
import dev.lmnaide.calendar.wear.model.longWhen
import dev.lmnaide.calendar.wear.model.nextEvent
import dev.lmnaide.calendar.wear.model.progress
import dev.lmnaide.calendar.wear.model.shortWhen
import dev.lmnaide.calendar.wear.model.titleOrPlaceholder
import dev.lmnaide.calendar.wear.model.upcomingEvents
import dev.lmnaide.calendar.wear.pendingLink
import dev.lmnaide.calendar.wear.wearContainer
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The event that's on now or coming up next, backed by a timeline so it flips immediately between events. */
class NextEventComplicationService : SuspendingTimelineComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? {
        val type = request.complicationType
        val container = applicationContext.wearContainer
        val state = container.wearSettings.state.value
        if (state.syncedAtMillis == 0L) {
            val syncData = data(type, "Sync", "Not synced", null, 0f, pendingLink(WearLink.Schedule)) ?: return null
            return ComplicationDataTimeline(syncData, emptyList())
        }
        val use24h = state.use24Hour
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        val events = upcomingEvents(container.loadIndex(), now.toLocalDate())
        val slots = complicationSlots(events, now)
        val after = slots.lastOrNull()?.until ?: now
        val defaultData = eventData(type, nextEvent(events, after), after, use24h) ?: return null
        val entries = slots.mapNotNull { slot ->
            val until = slot.until ?: return@mapNotNull null
            val entryData = eventData(type, slot.event, slot.from, use24h) ?: return@mapNotNull null
            TimelineEntry(
                TimeInterval(slot.from.atZone(zone).toInstant(), until.atZone(zone).toInstant()),
                entryData,
            )
        }
        return ComplicationDataTimeline(defaultData, entries)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        val use24h = applicationContext.wearContainer.wearSettings.state.value.use24Hour
        val start = LocalTime.of(10, 0)
        return data(type, Fmt.time(start, use24h), "Team lunch", Fmt.timeRange(start, start.plusHours(1), use24h), 0.4f)
    }

    private fun eventData(
        type: ComplicationType,
        event: Occurrence?,
        at: LocalDateTime,
        use24h: Boolean,
    ): ComplicationData? {
        if (event == null) {
            return data(type, "None", "Nothing planned", null, 0f, pendingLink(WearLink.Schedule))
        }
        return data(
            type = type,
            shortTime = shortWhen(event, at, use24h),
            title = event.event.titleOrPlaceholder,
            time = longWhen(event, at, use24h),
            progress = if (event.inAllDayLane) 0f else progress(event, at),
            tap = pendingLink(WearLink.Event(event.event.id, event.instanceId)),
        )
    }

    /** [time] is null when there is no event to show. */
    private fun data(
        type: ComplicationType,
        shortTime: String,
        title: String,
        time: String?,
        progress: Float,
        tap: PendingIntent? = null,
    ): ComplicationData? {
        val description = plain(listOfNotNull(title, time).joinToString(", "))
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_event)).build()
        val shortTitle = time?.let { plain(title) }
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(shortTime), description)
                .setTitle(shortTitle)
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(plain(title), description)
                .setTitle(time?.let(::plain))
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(progress, 0f, 1f, description)
                .setText(plain(shortTime))
                .setTitle(shortTitle)
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}

internal fun plain(text: String) = PlainComplicationText.Builder(text).build()
