package dev.lmnaide.calendar.wear

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

const val EXTRA_EVENT_ID = "dev.lmnaide.calendar.wear.EVENT_ID"
const val EXTRA_INSTANCE_ID = "dev.lmnaide.calendar.wear.INSTANCE_ID"
const val EXTRA_OPEN_TASKS = "dev.lmnaide.calendar.wear.OPEN_TASKS"
const val EXTRA_OPEN_SCHEDULE = "dev.lmnaide.calendar.wear.OPEN_SCHEDULE"
const val EXTRA_OPEN_QUICK_ADD = "dev.lmnaide.calendar.wear.OPEN_QUICK_ADD"
const val EXTRA_QUICK_ADD_TEXT = "dev.lmnaide.calendar.wear.QUICK_ADD_TEXT"

/** Where a tile or complication opens the app. */
sealed interface WearLink {
    data class Event(val eventId: Long, val instanceId: Long) : WearLink
    data object Tasks : WearLink
    data object Schedule : WearLink
    data class QuickAdd(val initialText: String? = null) : WearLink
}

/** Null when the app was opened from the launcher, which leaves it on the screen it was showing. */
fun Intent.wearLink(): WearLink? = when {
    getLongExtra(EXTRA_EVENT_ID, 0L) != 0L ->
        WearLink.Event(getLongExtra(EXTRA_EVENT_ID, 0L), getLongExtra(EXTRA_INSTANCE_ID, 0L))
    getBooleanExtra(EXTRA_OPEN_QUICK_ADD, false) ->
        WearLink.QuickAdd(getStringExtra(EXTRA_QUICK_ADD_TEXT)?.takeIf { it.isNotBlank() })
    getBooleanExtra(EXTRA_OPEN_TASKS, false) -> WearLink.Tasks
    getBooleanExtra(EXTRA_OPEN_SCHEDULE, false) -> WearLink.Schedule
    action == Intent.ACTION_VIEW -> WearLink.Schedule
    else -> null
}

fun Context.pendingLink(link: WearLink): PendingIntent {
    val intent = Intent(this, WearMainActivity::class.java)
    // Extras don't tell pending intents apart, so each kind of link has its own request code.
    val requestCode = when (link) {
        is WearLink.Event -> {
            intent.putExtra(EXTRA_EVENT_ID, link.eventId).putExtra(EXTRA_INSTANCE_ID, link.instanceId)
            1
        }
        WearLink.Tasks -> {
            intent.putExtra(EXTRA_OPEN_TASKS, true)
            2
        }
        WearLink.Schedule -> {
            intent.putExtra(EXTRA_OPEN_SCHEDULE, true)
            3
        }
        is WearLink.QuickAdd -> {
            intent.putExtra(EXTRA_OPEN_QUICK_ADD, true)
            link.initialText?.let { intent.putExtra(EXTRA_QUICK_ADD_TEXT, it) }
            4
        }
    }
    return PendingIntent.getActivity(
        this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
