package dev.lmnaide.calendar.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.lmnaide.calendar.data.EventColorArgb

/** Google Calendar's event color palette. */
enum class EventColors(val label: String, val argb: Int) {
    Tomato("Tomato", EventColorArgb.TOMATO),
    Flamingo("Flamingo", EventColorArgb.FLAMINGO),
    Tangerine("Tangerine", EventColorArgb.TANGERINE),
    Banana("Banana", EventColorArgb.BANANA),
    Sage("Sage", EventColorArgb.SAGE),
    Basil("Basil", EventColorArgb.BASIL),
    Peacock("Peacock", EventColorArgb.PEACOCK),
    Blueberry("Blueberry", EventColorArgb.BLUEBERRY),
    Lavender("Lavender", EventColorArgb.LAVENDER),
    Grape("Grape", EventColorArgb.GRAPE),
    Graphite("Graphite", EventColorArgb.GRAPHITE),
    Raspberry("Raspberry", EventColorArgb.RASPBERRY),
    Blossom("Blossom", EventColorArgb.BLOSSOM),
    Cocoa("Cocoa", EventColorArgb.COCOA),
    Apricot("Apricot", EventColorArgb.APRICOT),
    Lagoon("Lagoon", EventColorArgb.LAGOON),
    Seafoam("Seafoam", EventColorArgb.SEAFOAM),
    Sapphire("Sapphire", EventColorArgb.SAPPHIRE),
    Sky("Sky", EventColorArgb.SKY),
    Violet("Violet", EventColorArgb.VIOLET),
    Lilac("Lilac", EventColorArgb.LILAC);

    val color: Color get() = Color(argb)

    companion object {
        fun labelFor(argb: Int): String = entries.firstOrNull { it.argb == argb }?.label ?: "Custom"
    }
}

/** Past events fade toward the background, like Google Calendar's. */
fun Color.faded(surface: Color, past: Boolean): Color = if (past) lerp(this, surface, 0.55f) else this

fun Color.contentColor(): Color = if (luminance() > 0.55f) Color(0xFF1F1F1F) else Color.White
