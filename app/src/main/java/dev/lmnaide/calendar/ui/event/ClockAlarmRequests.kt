package dev.lmnaide.calendar.ui.event

import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.lmnaide.calendar.container
import dev.lmnaide.calendar.reminders.ClockAlarmController
import dev.lmnaide.calendar.reminders.ClockAlarmPolicy
import dev.lmnaide.calendar.reminders.ClockAlarmStatus
import dev.lmnaide.calendar.reminders.ClockBatch
import dev.lmnaide.calendar.ui.EventLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Starts sending Clock the high-importance alarms due within a day, then returns what to tell the user, or
 * null when there's nothing worth saying. [link] is the item just saved or viewed, so the message
 * can explain when its own alarms go to Clock. Clock gives no result back, so "added" means the
 * request went out, not that an alarm exists.
 *
 * Call it while the app is in front. [edited] notes that alarms from before an edit stay in Clock.
 * [manual] is a tap on the event page's button, which deserves an answer even when nothing changed.
 */
suspend fun sendClockAlarms(context: Context, link: EventLink? = null, edited: Boolean = false, manual: Boolean = false): String? {
    val controller = context.container.clockAlarms
    var batch = controller.addDue(context)
    if (manual && batch.sent == 0 && batch.waiting > 0 && !batch.unavailable) {
        delay(ClockAlarmController.CLOCK_GAP_MS)
        batch = controller.addDue(context)
    }
    val statuses = link?.let { controller.alarmsFor(it.eventId, it.instanceId).map { alarm -> ClockAlarmPolicy.status(alarm) } }.orEmpty()
    return clockAlarmMessage(batch, statuses, edited, manual)
}

/** After saving a formerly high-importance item at a lower level. Clock doesn't follow edits. */
const val CLOCK_ALARM_DROPPED_MESSAGE = "If Clock has alarms for this event, delete them in Clock too."

/** Uses the application context, so the toast outlives an activity that finishes right after saving. */
fun showClockAlarmMessage(context: Context, message: String) {
    Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
}

/** [statuses] are the saved or viewed item's alarms; empty when there's no such item or it isn't high importance. */
internal fun clockAlarmMessage(batch: ClockBatch, statuses: List<ClockAlarmStatus>, edited: Boolean, manual: Boolean): String? = when {
    batch.unavailable && (manual || statuses.isNotEmpty()) -> "Couldn't reach a Clock app. lmnaide's own reminders still work."
    batch.sent > 0 && (manual || statuses.isNotEmpty()) -> (if (batch.waiting == 0) "Added an alarm to Clock." else "Adding ${batch.sent + batch.waiting} alarms to Clock.") +
        if (edited && statuses.isNotEmpty()) " Delete any older alarms for this event in Clock." else ""
    ClockAlarmStatus.TOO_EARLY in statuses -> "Clock gets this event's alarms a day ahead."
    ClockAlarmStatus.UNSUPPORTED_TIME in statuses -> "Clock can't use one of this event's alarm times because of a clock change. lmnaide's own reminder still works."
    manual && batch.waiting > 0 -> "Clock is still finishing the previous alarm. Try again in a moment."
    manual && batch.waiting == 0 && ClockAlarmStatus.READY in statuses -> "Already added to Clock. Check Clock for the alarm."
    else -> null
}

/**
 * Returns a function that sends Clock alarms after a save. It runs in the activity's scope,
 * so it keeps going when the screen that saved closes right away.
 */
@Composable
fun rememberClockAlarmRequester(): (link: EventLink, edited: Boolean) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        val activity = context.findActivity()
        val requester: (EventLink, Boolean) -> Unit = { link, edited ->
            activity?.lifecycleScope?.launch {
                sendClockAlarms(activity, link, edited)?.let { showClockAlarmMessage(activity, it) }
            }
        }
        requester
    }
}

/** One muted line under a High importance choice. The event page shows the alarm's actual time and status. */
@Composable
fun ClockAlarmNote(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(
            Icons.Outlined.Alarm,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 1.dp).size(14.dp),
        )
        Text(
            "Adds Clock alarms 30 min before and at each notification time, a day ahead. " +
                "Clock won't follow later edits, so change or delete alarms there.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
