package dev.lmnaide.calendar.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.sp

/** Renders an API-created event title with an inline tappable "(API)" suffix. */
@Composable
fun ApiOriginTitle(title: String) {
    var showExplanation by remember { mutableStateOf(false) }
    val suffixColor = MaterialTheme.colorScheme.onSurfaceVariant
    val text = buildAnnotatedString {
        append(title)
        append(" ")
        withLink(
            LinkAnnotation.Clickable(
                tag = "api_origin",
                styles = TextLinkStyles(
                    style = SpanStyle(
                        color = suffixColor,
                        fontSize = 18.sp,
                    ),
                ),
                linkInteractionListener = { showExplanation = true },
            ),
        ) {
            append("(API)")
        }
    }
    Text(text, style = MaterialTheme.typography.headlineSmall)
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
