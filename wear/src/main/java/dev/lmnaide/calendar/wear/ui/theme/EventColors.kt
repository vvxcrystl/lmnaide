package dev.lmnaide.calendar.wear.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.lmnaide.calendar.domain.Occurrence
import java.time.LocalDateTime

private val Ink = Color(0xFF1F1F1F)

/** Past events fade toward the background, like Google Calendar's. */
fun Color.faded(surface: Color, past: Boolean): Color = if (past) lerp(this, surface, 0.55f) else this

fun Color.contentColor(): Color = if (luminance() > 0.55f) Ink else Color.White

/** Done tasks and finished events are drawn faded; open tasks stay prominent even when overdue. */
fun Occurrence.isPast(now: LocalDateTime): Boolean = when {
    isTask -> completed
    allDay -> lastDate < now.toLocalDate()
    else -> end <= now
}

data class ChipColors(val container: Color, val content: Color)

/** Background and text colors for an event drawn on [surface]. */
fun chipColors(occurrence: Occurrence, now: LocalDateTime, surface: Color): ChipColors =
    chipColors(Color(occurrence.color), occurrence.isPast(now), surface)

fun chipColors(color: Color, past: Boolean, surface: Color): ChipColors {
    val container = color.faded(surface, past)
    val content = when {
        !past -> container.contentColor()
        container.luminance() > 0.3f -> Ink.copy(alpha = 0.75f)
        else -> Color.White.copy(alpha = 0.75f)
    }
    return ChipColors(container, content)
}
