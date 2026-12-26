package dev.lmnaide.calendar.wear.ui.theme

import androidx.compose.ui.graphics.Color
import dev.lmnaide.calendar.wear.model.Today
import dev.lmnaide.calendar.wear.model.at
import dev.lmnaide.calendar.wear.model.event
import dev.lmnaide.calendar.wear.model.indexOf
import dev.lmnaide.calendar.wear.model.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class EventColorsTest {
    @Test
    fun `light colors get dark ink and dark colors get white`() {
        assertEquals(Color(0xFF1F1F1F), Color(0xFFF6BF26).contentColor())
        assertEquals(Color.White, Color(0xFF3F51B5).contentColor())
    }

    @Test
    fun `finished events and done tasks fade, but overdue open tasks don't`() {
        val yesterday = Today.minusDays(1)
        val occurrences = indexOf(
            event("Over", at(8), at(9)),
            task("Open", yesterday),
            task("Done", yesterday, done = true),
        ).occurrences(yesterday, Today).associateBy { it.event.title }
        fun container(title: String) = chipColors(occurrences.getValue(title), at(12), Color.Black).container

        val full = Color(occurrences.getValue("Open").color)
        assertEquals(full, container("Open"))
        assertNotEquals(full, container("Over"))
        assertEquals(container("Over"), container("Done"))
    }
}
