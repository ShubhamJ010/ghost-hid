package com.sj010.ghid.ui.combos.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sj010.ghid.GhostHidApp
import com.sj010.ghid.domain.model.Combo
import com.sj010.ghid.domain.model.TargetOs
import com.sj010.ghid.service.HidService
import com.sj010.ghid.ui.common.os.OsGlyph
import com.sj010.ghid.ui.common.sequence.PayloadSuggestionRow
import com.sj010.ghid.ui.common.sequence.SequencePreview
import com.sj010.ghid.ui.common.sequence.applyPayloadCompletion
import com.sj010.ghid.ui.common.sequence.findPayloadCompletion

import com.sj010.ghid.ui.theme.ExpressiveShapes

import java.util.Locale

/**
 * Full-screen combo editor. The scrollable form owns the identity fields and the single
 * sequence field, while the commit bar is pinned above the keyboard so Cancel and Save
 * are always reachable while typing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComboEditorScreen(
    initial: Combo?,
    initialScheme: String = "",
    service: HidService?,
    defaultOs: TargetOs? = null,
    onDismiss: () -> Unit,
    onSave: (Combo) -> Unit
) {
    val detectedOs by service?.effectiveTargetOs?.collectAsState()
        ?: remember { mutableStateOf(defaultOs ?: TargetOs.WINDOWS) }
    val resolvedDefaultOs = defaultOs ?: (if (detectedOs.isKnown) detectedOs else TargetOs.WINDOWS)
    val state = remember(initial, initialScheme, resolvedDefaultOs) {
        ComboEditorState(initial, initialScheme, resolvedDefaultOs)
    }
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var showEmojiPicker by remember { mutableStateOf(false) }
    val payloadsSnapshot by GhostHidApp.instance.payloadRepository.payloads.collectAsState()
    val knownPayloads = remember(payloadsSnapshot, initial) {
        GhostHidApp.instance.payloadRepository.knownNames() +
            initial?.payloads.orEmpty().keys.map { it.uppercase(Locale.ROOT) }
    }
    val payloadNames = remember(payloadsSnapshot, initial) {
        (payloadsSnapshot.map { it.name } + initial?.payloads.orEmpty().keys).distinct()
    }
    var sequenceField by remember(state) { mutableStateOf(TextFieldValue(state.scheme)) }
    val payloadCompletion = remember(sequenceField, payloadNames) {
        findPayloadCompletion(sequenceField.text, sequenceField.selection, payloadNames)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                // -----------------------------------------------------------
                // Header
                // -----------------------------------------------------------
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel and close")
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (initial == null) "New combo" else "Edit combo",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Paste a sequence, test it, then save.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(ExpressiveShapes.Arch)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Keyboard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // -----------------------------------------------------------
                // Scrollable form
                // -----------------------------------------------------------
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "TARGET OS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TargetOs.entries.filter { it.isKnown }.forEach { os ->
                            val selected = state.os == os
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    state.os = os
                                },
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = if (selected) {
                                    BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                } else null,
                                modifier = Modifier.height(42.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OsGlyph(
                                        os = os,
                                        modifier = Modifier.size(18.dp),
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Spacer(modifier = Modifier.width(7.dp))
                                    Text(
                                        text = os.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ComboIconSlot(
                            emoji = state.emoji,
                            os = state.os,
                            onClick = { showEmojiPicker = true }
                        )

                        OutlinedTextField(
                            value = state.name,
                            onValueChange = { state.name = it },
                            label = { Text("Name") },
                            placeholder = { Text("e.g. Open Terminal") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp)
                        )
                    }

                    OutlinedTextField(
                        value = state.description,
                        onValueChange = { state.description = it },
                        label = { Text("Description (optional)") },
                        placeholder = { Text("What does this combo do?") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp)
                    )

                    OutlinedTextField(
                        value = sequenceField,
                        onValueChange = {
                            sequenceField = it
                            state.scheme = it.text
                        },
                        label = { Text("Sequence") },
                        placeholder = { Text("{ctrl+l}{100ms}", fontFamily = FontFamily.Monospace) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 6,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp
                        ),
                        isError = state.analysis.isInvalid,
                        supportingText = {
                            Text(
                                text = state.analysis.error
                                    ?: "Use {chords}, {delays}, {text}, and {PAYLOADS}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        trailingIcon = {
                            if (sequenceField.text.isNotEmpty()) {
                                IconButton(onClick = {
                                    state.scheme = ""
                                    sequenceField = TextFieldValue("")
                                }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear sequence")
                                }
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                        )
                    )

                    if (payloadCompletion != null) {
                        PayloadSuggestionRow(
                            suggestions = payloadCompletion.suggestions,
                            onPick = { name ->
                                val applied = applyPayloadCompletion(sequenceField.text, payloadCompletion, name)
                                sequenceField = applied
                                state.scheme = applied.text
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val clip = clipboard.getText()?.text
                                if (!clip.isNullOrBlank()) {
                                    val text = clip.trim()
                                    state.scheme = text
                                    sequenceField = TextFieldValue(text, TextRange(text.length))
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        ) {
                            Icon(
                                Icons.Default.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text("Paste", fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                service?.executeCombo(state.scheme)
                            },
                            enabled = service != null && state.analysis.canSend,
                            modifier = Modifier
                                .weight(1.25f)
                                .height(52.dp),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text("Send test", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }

                // -----------------------------------------------------------
                // Pinned dock: live parse status above the commit bar so the
                // sequence can be inspected while the keyboard is up.
                // -----------------------------------------------------------
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SequencePreview(
                            analysis = state.analysis,
                            knownPayloads = knownPayloads,
                            compact = true,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(58.dp),
                                shape = CircleShape,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Text(
                                    text = "Cancel",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSave(state.build())
                                },
                                enabled = state.canSave,
                                modifier = Modifier
                                    .weight(1.35f)
                                    .height(58.dp),
                                shape = CircleShape
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(21.dp))
                                Spacer(modifier = Modifier.width(7.dp))
                                Text(
                                    text = "Save combo",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEmojiPicker) {
        EmojiPickerScreen(
            selected = state.emoji,
            os = state.os,
            onSelect = { emoji ->
                state.emoji = emoji
                showEmojiPicker = false
            },
            onClear = {
                state.emoji = ""
                showEmojiPicker = false
            },
            onDismiss = { showEmojiPicker = false }
        )
    }
}
