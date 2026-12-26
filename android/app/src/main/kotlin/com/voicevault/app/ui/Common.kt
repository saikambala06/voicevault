package com.voicevault.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.voicevault.app.R
import com.voicevault.app.VaultApp
import com.voicevault.app.data.FileKind
import com.voicevault.app.data.VaultFile

@Composable
fun vaultApp(): VaultApp = LocalContext.current.applicationContext as VaultApp

@Composable
fun VaultIcon(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), description, modifier, tint)

@Composable
fun IconAction(@DrawableRes icon: Int, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, modifier, enabled) { VaultIcon(icon, description) }

/** The one marigold button: tap it and speak. */
@Composable
fun MicButton(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 72.dp, description: String = "Search by voice") {
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.shadow(6.dp, CircleShape).size(size),
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer),
    ) {
        VaultIcon(R.drawable.ic_mic, description, Modifier.size(size * 0.45f))
    }
}

/** The file's preview, or its type icon when there is none. */
@Composable
fun Preview(file: VaultFile, modifier: Modifier = Modifier, iconSize: Dp = 28.dp) {
    val app = vaultApp()
    val tint = file.kind.color
    Box(modifier.background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        VaultIcon(file.kind.icon, null, Modifier.size(iconSize), tint)
        if (file.hasThumb) {
            AsyncImage(
                model = app.api.thumbUrl(file),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** A square in the grid. Photos and videos speak for themselves; everything else also shows its name. */
@Composable
fun FileTile(file: VaultFile, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    val isPicture = file.kind == FileKind.IMAGE || file.kind == FileKind.VIDEO
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = file.name; this.selected = selected },
    ) {
        if (isPicture && file.hasThumb) {
            Preview(file, Modifier.fillMaxSize())
        } else {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
                Preview(file, Modifier.fillMaxWidth().weight(1f))
                Text(
                    file.name,
                    Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (file.kind == FileKind.VIDEO && file.hasThumb) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(start = 2.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VaultIcon(R.drawable.ic_play_arrow, null, Modifier.size(16.dp), Color.White)
                Text(file.durationMs?.let(::formatDuration) ?: "Video", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (selected) SelectedMark(shape)
    }
}

@Composable
private fun SelectedMark(shape: RoundedCornerShape) {
    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), shape)
            .border(3.dp, MaterialTheme.colorScheme.primary, shape)
            .padding(6.dp),
    ) {
        VaultIcon(R.drawable.ic_check_circle, null, Modifier.size(24.dp).background(MaterialTheme.colorScheme.onPrimary, CircleShape), MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun FileRow(file: VaultFile, folderName: String?, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Preview(file, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                listOfNotNull(folderName, formatDate(file.takenTime ?: file.savedTime), formatSize(file.size)).joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (file.note.isNotEmpty()) {
                Text(file.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** Used when there is nothing to show, with one clear thing to do next. */
@Composable
fun Message(@DrawableRes icon: Int, title: String, modifier: Modifier = Modifier, detail: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VaultIcon(icon, null, Modifier.size(40.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(detail, Modifier.widthIn(max = 320.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (action != null) Button(onAction, Modifier.padding(top = 8.dp)) { Text(action) }
    }
}

@Composable
fun ConfirmDialog(title: String, detail: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(detail) },
        confirmButton = {
            TextButton({ onDismiss(); onConfirm() }) { Text(action, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Asks for one line of text. [onSubmit] returns a problem to show, or null when it worked. */
@Composable
fun TextDialog(
    title: String,
    label: String,
    action: String,
    initial: String = "",
    withVoice: Boolean = false,
    allowEmpty: Boolean = false,
    onSubmit: suspend (String) -> String?,
    onDismiss: () -> Unit,
) {
    // Select the name but not the extension, so typing replaces the right part.
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.lastIndexOf('.').takeIf { it > 0 && !withVoice } ?: initial.length)))
    }
    var problem by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val ready = (allowEmpty || value.text.isNotBlank()) && submitting == null
    val submit = { if (ready) submitting = value.text }

    LaunchedEffect(submitting) {
        val text = submitting ?: return@LaunchedEffect
        problem = onSubmit(text)
        if (problem == null) onDismiss() else submitting = null
    }
    LaunchedEffect(Unit) { if (!withVoice) focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it; problem = null },
                label = { Text(label) },
                singleLine = !withVoice,
                isError = problem != null,
                supportingText = problem?.let { { Text(it) } },
                trailingIcon = if (withVoice) ({ IconAction(R.drawable.ic_mic, "Speak instead of typing") { listening = true } }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { submit() },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton({ submit() }, enabled = ready) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
    if (listening) {
        VoiceSheet(
            prompt = "Say the words you'll search for",
            onHeard = { heard -> value = appendSpoken(value.text, heard.first()); listening = false },
            onDismiss = { listening = false },
        )
    }
}

fun appendSpoken(text: String, spoken: String): TextFieldValue {
    val joined = if (text.isBlank()) spoken else "${text.trimEnd()}, $spoken"
    return TextFieldValue(joined, TextRange(joined.length))
}
