package dev.lmnaide.calendar.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lmnaide.calendar.data.Importance
import dev.lmnaide.calendar.domain.Occurrence
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.cos
import kotlin.math.sin

/** Done tasks and finished events are drawn faded; open tasks stay prominent even when overdue. */
private fun Occurrence.isPast(now: LocalDateTime): Boolean = when {
    isTask -> completed
    allDay -> lastDate < now.toLocalDate()
    else -> end <= now
}

private fun Occurrence.titleText() = event.title.ifBlank { "(No title)" }

private fun Occurrence.titleDecoration() = if (completed) TextDecoration.LineThrough else null

/** The check circle shown in front of task titles. */
@Composable
fun TaskCheck(completed: Boolean, tint: Color, size: Dp) {
    Icon(
        if (completed) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
        contentDescription = if (completed) "Completed task" else "Task",
        tint = tint,
        modifier = Modifier.size(size),
    )
}

/**
 * A [TaskCheck] that pops when it's ticked or unticked here. Ticking also sends a ring and a few
 * sparks out from the circle in its color. It only animates on a change, never on first appearance,
 * so scrolling a list of tasks stays still.
 */
@Composable
fun AnimatedTaskCheck(completed: Boolean, tint: Color, size: Dp) {
    val scale = remember { Animatable(1f) }
    val burst = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(completed) }
    LaunchedEffect(completed) {
        if (completed == shown) return@LaunchedEffect
        shown = completed
        if (completed) {
            launch {
                burst.snapTo(0f)
                burst.animateTo(1f, Motion.enter(Motion.LONG))
            }
            scale.snapTo(0.5f)
            scale.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium))
        } else {
            burst.snapTo(1f)
            scale.snapTo(0.85f)
            scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
        }
    }
    Box(
        Modifier
            .drawBehind {
                val p = burst.value
                if (p >= 1f) return@drawBehind
                val fade = 1f - p
                val radius = this.size.minDimension / 2f
                drawCircle(tint.copy(alpha = fade), radius * (0.9f + 0.6f * p), style = Stroke(2.dp.toPx() * fade))
                repeat(6) { i ->
                    val angle = Math.toRadians(30.0 + 60.0 * i)
                    val distance = radius * (1.1f + 0.55f * p)
                    val spark = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * distance
                    drawCircle(tint.copy(alpha = fade), 1.5.dp.toPx() * fade + 0.5f, spark)
                }
            }
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value },
    ) {
        TaskCheck(completed, tint, size)
    }
}

/**
 * A solid colored dot marking importance, ringed in [ring] so it still shows on a chip that has
 * taken the same importance color.
 */
@Composable
fun ImportanceDot(importance: Importance, ring: Color, modifier: Modifier = Modifier, size: Dp = 9.dp) {
    ColorDot(
        Color(importance.argb),
        modifier
            .semantics { contentDescription = "${importance.label} importance" }
            .border(1.dp, ring, CircleShape),
        size,
    )
}

/** Background and text colors for an event chip. */
@Composable
private fun chipColors(occurrence: Occurrence, now: LocalDateTime): Pair<Color, Color> {
    val surface = MaterialTheme.colorScheme.surface
    val base = Color(occurrence.color)
    val past = occurrence.isPast(now)
    val background = base.faded(surface, past)
    val content = when {
        !past -> background.contentColor()
        // Faded chips are pastel in light mode and muted in dark mode; keep their text quiet but legible.
        background.luminance() > 0.3f -> Color(0xFF1F1F1F).copy(alpha = 0.75f)
        else -> Color.White.copy(alpha = 0.75f)
    }
    return background to content
}

/** An event placed in the hourly grid. */
@Composable
fun GridEventBlock(
    occurrence: Occurrence,
    timeText: String,
    height: Dp,
    now: LocalDateTime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val (background, content) = chipColors(occurrence, now)
    val titleSize = if (compact) 11 else 13
    val lineHeight = titleSize + 3
    val text = chipText(height - 2.dp, lineHeight)
    val line = lineHeight * text.scale
    val showTime = height.value >= (if (compact) 56 else 40) * text.scale
    val titleLines = ((height.value - 6 - if (showTime) line else 0f) / line).toInt().coerceIn(1, 4)
    // A block with room for one line centers it without padding, so short tasks aren't cut off at the bottom.
    val oneLine = !showTime && titleLines == 1
    Box(
        modifier
            .clip(RoundedCornerShape(if (compact) 6.dp else 8.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = if (oneLine) Alignment.CenterStart else Alignment.TopStart,
    ) {
        Column(Modifier.padding(horizontal = if (compact) 4.dp else 8.dp, vertical = if (oneLine) 0.dp else 3.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = if (oneLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (occurrence.isTask) {
                    TaskCheck(occurrence.completed, content, size = (titleSize + 1).dp * text.scale)
                }
                Text(
                    occurrence.titleText(),
                    fontSize = text.sp(titleSize),
                    lineHeight = text.sp(lineHeight),
                    fontWeight = FontWeight.Medium,
                    color = content,
                    textDecoration = occurrence.titleDecoration(),
                    maxLines = titleLines,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.merge(TightLines),
                    modifier = Modifier.weight(1f),
                )
                if (!compact) occurrence.event.importance?.let { ImportanceDot(it, content, Modifier.padding(top = if (oneLine) 0.dp else 3.dp)) }
            }
            if (showTime) {
                Text(
                    timeText,
                    fontSize = text.sp(titleSize - 1),
                    lineHeight = text.sp(lineHeight),
                    color = content.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Narrow blocks keep the whole width for the title and tuck the dot into the corner.
        if (compact) occurrence.event.importance?.let {
            ImportanceDot(it, content, Modifier.align(Alignment.TopEnd).padding(2.dp), size = 6.dp)
        }
    }
}

/** Text sizes for a chip of fixed [height]. */
private class ChipText(val scale: Float, private val fontScale: Float) {
    /** [size] at this chip's [scale], in sp. */
    fun sp(size: Int): TextUnit = (size * scale / fontScale).sp
}

/**
 * Chips can't grow, so their text follows the user's font size only as far as one line of
 * [lineHeight] still fits [height]. Text never shrinks below its unscaled size.
 */
@Composable
private fun chipText(height: Dp, lineHeight: Int): ChipText {
    val fontScale = LocalDensity.current.fontScale
    return ChipText(fontScale.coerceAtMost(maxOf(1f, height.value / lineHeight)), fontScale)
}

/** Drops the spacing line height adds above the first line and below the last, so text fits short chips. */
private val TightLines = TextStyle(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))

/** A one-line chip for all-day lanes and the month grid. */
@Composable
fun EventBar(
    occurrence: Occurrence,
    now: LocalDateTime,
    modifier: Modifier = Modifier,
    fontSize: Int = 12,
    compactMonth: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val (background, content) = chipColors(occurrence, now)
    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = if (compactMonth) 3.dp else 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val text = chipText(maxHeight - 1.dp, fontSize + 2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (occurrence.isTask) TaskCheck(occurrence.completed, content, size = fontSize.dp * text.scale)
            Text(
                occurrence.titleText(),
                fontSize = text.sp(fontSize),
                lineHeight = text.sp(fontSize + 2),
                fontWeight = FontWeight.Medium,
                color = content,
                textDecoration = occurrence.titleDecoration(),
                maxLines = 1,
                softWrap = !compactMonth,
                overflow = if (compactMonth) TextOverflow.Clip else TextOverflow.Ellipsis,
                style = LocalTextStyle.current.merge(TightLines),
                modifier = Modifier.weight(1f, fill = false),
            )
            // After the title, as on grid blocks, so it isn't read as a second check circle in front of a task.
            occurrence.event.importance?.let { ImportanceDot(it, content, size = if (compactMonth) 6.dp else 7.dp) }
        }
    }
}

/** A full-width event card used in the schedule and search lists. */
@Composable
fun EventCard(
    occurrence: Occurrence,
    time: String,
    detail: String?,
    now: LocalDateTime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleTask: (() -> Unit)? = null,
) {
    // Ticking a task off, or an event ending, fades the card rather than snapping it.
    val (targetBackground, targetContent) = chipColors(occurrence, now)
    val background by animateColorAsState(targetBackground, Motion.move(), label = "card background")
    val content by animateColorAsState(targetContent, Motion.move(), label = "card content")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = if (occurrence.isTask) 4.dp else 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        if (occurrence.isTask) {
            val haptics = LocalHapticFeedback.current
            IconButton(onClick = {
                haptics.performHapticFeedback(if (occurrence.completed) HapticFeedbackType.ToggleOff else HapticFeedbackType.Confirm)
                onToggleTask?.invoke()
            }, enabled = onToggleTask != null, modifier = Modifier.size(40.dp)) {
                AnimatedTaskCheck(occurrence.completed, content, size = 22.dp)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                occurrence.titleText(),
                style = MaterialTheme.typography.titleSmall,
                color = content,
                textDecoration = occurrence.titleDecoration(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(time, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.85f), maxLines = 1)
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        occurrence.event.importance?.let { ImportanceDot(it, content, Modifier.padding(start = 8.dp), size = 12.dp) }
    }
}

/** A compact single-line slice for a High-importance task in Schedule view. */
@Composable
fun CompactTaskSlice(
    occurrence: Occurrence,
    timeLabel: String?,
    now: LocalDateTime,
    onClick: () -> Unit,
    onToggleTask: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val (targetBackground, targetContent) = chipColors(occurrence, now)
    val background by animateColorAsState(targetBackground, Motion.move(), label = "task slice background")
    val content by animateColorAsState(targetContent, Motion.move(), label = "task slice content")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
    ) {
        val haptics = LocalHapticFeedback.current
        IconButton(
            onClick = {
                haptics.performHapticFeedback(if (occurrence.completed) HapticFeedbackType.ToggleOff else HapticFeedbackType.Confirm)
                onToggleTask?.invoke()
            },
            enabled = onToggleTask != null,
            modifier = Modifier.size(36.dp),
        ) {
            AnimatedTaskCheck(occurrence.completed, content, size = 20.dp)
        }
        val label = if (timeLabel != null) "${occurrence.titleText()} · $timeLabel" else occurrence.titleText()
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            color = content,
            textDecoration = occurrence.titleDecoration(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        occurrence.event.importance?.let { ImportanceDot(it, content, Modifier.padding(start = 8.dp), size = 10.dp) }
    }
}

/** A compact single-line summary slice for a day's non-high pending tasks in Schedule view. */
@Composable
fun PendingTasksSlice(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(
            Icons.Outlined.TaskAlt,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            if (count == 1) "1 pending task" else "$count pending tasks",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Day-of-month number, circled when it's today. */
@Composable
fun DayNumber(
    date: LocalDate,
    today: LocalDate,
    size: Dp,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    selected: Boolean = false,
    fontSize: Int = 14,
) {
    val colors = MaterialTheme.colorScheme
    val isToday = date == today
    val background = when {
        isToday -> colors.primary
        selected -> colors.primaryContainer
        else -> Color.Transparent
    }
    val content = when {
        isToday -> colors.onPrimary
        selected -> colors.onPrimaryContainer
        dimmed -> colors.onSurfaceVariant.copy(alpha = 0.55f)
        else -> colors.onSurface
    }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            date.dayOfMonth.toString(),
            fontSize = fontSize.sp,
            fontWeight = if (isToday || selected) FontWeight.Medium else FontWeight.Normal,
            fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
            color = content,
        )
    }
}

/** Small colored dot used for calendars and event colors. */
@Composable
fun ColorDot(color: Color, modifier: Modifier = Modifier, size: Dp = 12.dp) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}
