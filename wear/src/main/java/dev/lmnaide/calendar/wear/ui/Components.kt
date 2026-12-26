package dev.lmnaide.calendar.wear.ui

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.wear.model.pendingTasks
import dev.lmnaide.calendar.wear.model.titleOrPlaceholder
import dev.lmnaide.calendar.wear.ui.theme.ChipColors
import dev.lmnaide.calendar.wear.ui.theme.chipColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import kotlin.math.cos
import kotlin.math.sin

private val CardShape = RoundedCornerShape(16.dp)
private val CardMinHeight = 48.dp

private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** Ticking a task off, or an event ending, fades its card rather than snapping it. */
@Composable
private fun ChipColors.animated(): ChipColors {
    val container by animateColorAsState(container, tween(300, easing = Emphasized), label = "card container")
    val content by animateColorAsState(content, tween(300, easing = Emphasized), label = "card content")
    return ChipColors(container, content)
}

/** The current time, moving on the minute and catching up when the watch wakes. */
@Composable
fun rememberNow(): State<LocalDateTime> {
    val clock = remember {
        flow {
            while (true) {
                emit(LocalDateTime.now())
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }
    return clock.collectAsStateWithLifecycle(remember { LocalDateTime.now() })
}

/** Shrinks and fades a row without a container of its own at the screen's edges, like the cards. */
fun Modifier.transformedRow(scope: TransformingLazyColumnItemScope, spec: TransformationSpec): Modifier {
    val surface = scope.SurfaceTransformation(spec)
    return fillMaxWidth()
        .transformedHeight(scope, spec)
        .graphicsLayer { with(surface) { applyContainerTransformation() } }
        .graphicsLayer { with(surface) { applyContentTransformation() } }
}

/** A quiet centered line, like "Nothing planned today". */
@Composable
fun QuietText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** An event in its own color: title, time, and location on its own line. */
@Composable
fun EventCard(
    occurrence: Occurrence,
    time: String,
    now: LocalDateTime,
    onClick: () -> Unit,
    modifier: Modifier,
    transformation: SurfaceTransformation,
) {
    val (container, content) = chipColors(occurrence, now, MaterialTheme.colorScheme.background).animated()
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = CardMinHeight),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        transformation = transformation,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                occurrence.event.titleOrPlaceholder,
                style = MaterialTheme.typography.titleMedium,
                color = content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ImportanceMark(occurrence, filled = true, content)
        }
        Text(time, style = MaterialTheme.typography.bodySmall, color = content)
        if (occurrence.event.location.isNotBlank()) {
            Text(
                occurrence.event.location,
                style = MaterialTheme.typography.bodySmall,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A task with a check circle that ticks it in place. Tapping the rest opens it. [details] sit under
 * the title. A [filled] card takes the task's color; otherwise only the check does.
 */
@Composable
fun TaskCard(
    task: Occurrence,
    done: Boolean,
    filled: Boolean,
    details: String?,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier,
    transformation: SurfaceTransformation,
) {
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when {
        filled -> chipColors(Color(task.color), done, scheme.background)
        else -> ChipColors(scheme.surfaceContainer, if (done) scheme.onSurfaceVariant else scheme.onSurface)
    }.animated()
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = CardMinHeight),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        contentPadding = PaddingValues(start = 4.dp, end = 14.dp),
        transformation = transformation,
    ) {
        Row(Modifier.heightIn(min = CardMinHeight), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    haptics.tick(done)
                    onToggle()
                },
                modifier = Modifier.size(48.dp).semantics {
                    contentDescription = if (done) "Mark uncompleted" else "Mark completed"
                    stateDescription = if (done) "Completed" else "Not completed"
                },
            ) {
                TaskCheck(done, if (filled) content else Color(task.color))
            }
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(
                    task.event.titleOrPlaceholder,
                    style = MaterialTheme.typography.titleSmall,
                    color = content,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!details.isNullOrEmpty()) {
                    Text(details, style = MaterialTheme.typography.bodySmall, color = if (filled) content else scheme.onSurfaceVariant)
                }
            }
            ImportanceMark(task, filled, content)
        }
    }
}

/** A day's folded tasks. The icon lines up with the check circles of the tasks above it. */
@Composable
fun PendingTasksCard(count: Int, onClick: () -> Unit, modifier: Modifier, transformation: SurfaceTransformation) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = CardMinHeight),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHigh, contentColor = colors.onSurface),
        contentPadding = PaddingValues(start = 4.dp, end = 14.dp),
        transformation = transformation,
    ) {
        Row(Modifier.heightIn(min = CardMinHeight), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.TaskAlt, contentDescription = null, tint = colors.primary, modifier = Modifier.size(22.dp))
            }
            Text(pendingTasks(count), style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** Confirm when ticking, toggle-off when reopening, as on the phone. */
fun HapticFeedback.tick(wasDone: Boolean) =
    performHapticFeedback(if (wasDone) HapticFeedbackType.ToggleOff else HapticFeedbackType.Confirm)

/**
 * Keeps ticked tasks where they are for a moment, so the check shows before the list moves on. A
 * tick itself saves at once. [T] is the list being shown.
 */
class TickHold<T : Any>(private val animates: () -> Boolean) {
    private val ticked = mutableStateMapOf<String, Boolean>()
    var ticks by mutableIntStateOf(0)
        private set

    /** The list to keep showing, or null to follow the current one. */
    var held by mutableStateOf<T?>(null)
        private set

    fun isDone(task: Occurrence): Boolean = ticked[task.key] ?: task.completed

    /** Flips [task] while [showing] stays up, and returns whether it's now done. */
    fun toggle(task: Occurrence, showing: T): Boolean {
        val done = !isDone(task)
        if (animates()) {
            held = showing
            ticked[task.key] = done
            ticks++
        }
        return done
    }

    fun release() {
        ticked.clear()
        held = null
    }
}

/** How long a ticked row stays in place before it moves, as on the phone. */
private const val HOLD_MS = 650L

@Composable
fun <T : Any> rememberTickHold(): TickHold<T> {
    val hold = remember { TickHold<T>(ValueAnimator::areAnimatorsEnabled) }
    // Each tick restarts the wait, so several quick ones move together.
    LaunchedEffect(hold.ticks) {
        if (hold.ticks == 0) return@LaunchedEffect
        delay(HOLD_MS)
        hold.release()
    }
    return hold
}

/**
 * A check circle that pops when it changes, but not when it first appears. Ticking also sends out a
 * ring and six sparks, as on the phone.
 */
@Composable
private fun TaskCheck(done: Boolean, tint: Color) {
    val scale = remember { Animatable(1f) }
    val burst = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(done) }
    LaunchedEffect(done) {
        if (done == shown) return@LaunchedEffect
        shown = done
        burst.snapTo(if (done) 0f else 1f)
        launch { burst.animateTo(1f, tween(400, easing = EmphasizedDecelerate)) }
        scale.snapTo(if (done) 0.5f else 0.85f)
        scale.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium))
    }
    Icon(
        if (done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(24.dp)
            .drawBehind {
                val p = burst.value
                if (p >= 1f) return@drawBehind
                val fade = 1f - p
                val color = tint.copy(alpha = tint.alpha * fade)
                val radius = size.minDimension / 2f
                drawCircle(color, radius * (0.9f + 0.6f * p), style = Stroke(2.dp.toPx() * fade))
                repeat(6) { i ->
                    val angle = Math.toRadians(30.0 + 60.0 * i)
                    val spark = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (radius * (1.1f + 0.55f * p))
                    drawCircle(color, 1.5.dp.toPx() * fade + 0.5f, spark)
                }
            }
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
    )
}

/**
 * Marks importance with a dot in its color. A card [filled] with that same color gets a flag, since
 * the dot would look like a second, empty check circle.
 */
@Composable
private fun ImportanceMark(occurrence: Occurrence, filled: Boolean, content: Color) {
    val importance = occurrence.event.importance ?: return
    val label = "${importance.label} importance"
    if (filled && occurrence.color == importance.argb) {
        Icon(
            Icons.Filled.Flag,
            contentDescription = label,
            tint = content,
            modifier = Modifier.padding(start = 6.dp).size(16.dp),
        )
    } else {
        Box(
            Modifier
                .padding(start = 8.dp)
                .semantics { contentDescription = label }
                .size(9.dp)
                .background(Color(importance.argb), CircleShape)
                .border(1.dp, content, CircleShape),
        )
    }
}

/** An icon beside text, for the event page. */
@Composable
fun IconRow(modifier: Modifier = Modifier, icon: @Composable () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { icon() }
        content()
    }
}
