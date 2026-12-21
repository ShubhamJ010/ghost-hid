package com.sj010.ghid.ui.common.sequence

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import java.util.Locale

private val payloadNamePattern = Regex("^[A-Z][A-Z0-9_]*$")

data class PayloadCompletion(
    val start: Int,
    val end: Int,
    val suggestions: List<String>
)

/** Finds the payload name being edited inside an open brace at the cursor. */
fun findPayloadCompletion(text: String, selection: TextRange, names: Iterable<String>): PayloadCompletion? {
    if (!selection.collapsed) return null
    val cursor = selection.start.coerceIn(0, text.length)
    val open = text.lastIndexOf('{', cursor - 1)
    if (open < 0) return null
    if (open > 0 && text[open - 1] == '{') return null
    val typed = text.substring(open + 1, cursor)
    if (typed.any { !(it.isLetterOrDigit() || it == '_') }) return null

    val close = text.indexOf('}', open + 1)
    val end = if (close > cursor && text.substring(cursor, close).all { it.isLetterOrDigit() || it == '_' }) {
        close + 1
    } else {
        cursor
    }
    val prefix = typed.uppercase(Locale.ROOT)
    val suggestions = names
        .map { it.trim().uppercase(Locale.ROOT) }
        .filter { it.matches(payloadNamePattern) }
        .distinct()
        .sorted()
        .filter { prefix.isEmpty() || it.startsWith(prefix) }
    if (suggestions.isEmpty()) return null
    return PayloadCompletion(open, end, suggestions)
}

fun applyPayloadCompletion(text: String, completion: PayloadCompletion, name: String): TextFieldValue {
    val replacement = "{$name}"
    val updated = text.replaceRange(completion.start, completion.end, replacement)
    return TextFieldValue(updated, TextRange(completion.start + replacement.length))
}

@Composable
fun PayloadSuggestionRow(
    suggestions: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "PAYLOAD",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        suggestions.forEach { name ->
            Surface(
                onClick = { onPick(name) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Text(
                    text = "{$name}",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
