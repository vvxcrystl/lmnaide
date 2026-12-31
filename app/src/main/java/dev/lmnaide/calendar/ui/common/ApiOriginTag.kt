package dev.lmnaide.calendar.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Renders an API-created event title with an inline tappable tinted "API" badge. */
@Composable
fun ApiOriginTitle(title: String) {
    var showExplanation by remember { mutableStateOf(false) }
    val tint = MaterialTheme.colorScheme.primary
    val text = buildAnnotatedString {
        append(title)
        append(" ")
        appendInlineContent("api_tag", "[API]")
    }
    val inlineContent = mapOf(
        "api_tag" to InlineTextContent(
            Placeholder(
                width = 36.sp,
                height = 20.sp,
                placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
            ),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                Text(
                    "API",
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(tint.copy(alpha = 0.12f))
                        .clickable(onClickLabel = "Show event origin") { showExplanation = true }
                        .semantics { contentDescription = "Added programmatically via the calendar API" }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        },
    )
    Text(
        text = text,
        inlineContent = inlineContent,
        style = MaterialTheme.typography.headlineSmall,
    )
    if (showExplanation) {
        AlertDialog(
            onDismissRequest = { showExplanation = false },
            title = { Text("Added programmatically") },
            text = { Text("This event was added programmatically through the calendar API.") },
            confirmButton = {
                TextButton(onClick = { showExplanation = false }) { Text("Got it") }
            },
        )
    }
}
