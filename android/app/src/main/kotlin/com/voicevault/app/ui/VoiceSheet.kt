package com.voicevault.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voicevault.app.R
import com.voicevault.app.voice.VOICE_LANGUAGES
import com.voicevault.app.voice.VoiceInput
import com.voicevault.app.voice.VoiceInput.State

/** Listens as soon as it opens. [onHeard] gets every way the sentence may have been meant, best first. */
@Composable
fun VoiceSheet(prompt: String, onHeard: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val app = vaultApp()
    val context = LocalContext.current
    val voice = remember { VoiceInput(context.applicationContext) }
    val state by voice.state.collectAsStateWithLifecycle()
    val language by app.preferences.voiceLanguage.flow.collectAsStateWithLifecycle()
    fun micAllowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    var allowed by remember { mutableStateOf(micAllowed()) }
    var refused by remember { mutableStateOf(false) }
    val askForMic = rememberLauncherForActivityResult(RequestPermission()) { allowed = it; refused = !it }

    // Some phones only offer speech recognition through a screen of its own.
    var noRecognizer by remember { mutableStateOf(false) }
    val systemRecognizer = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty().filter { it.isNotBlank() }
        if (result.resultCode == Activity.RESULT_OK && heard.isNotEmpty()) onHeard(heard) else onDismiss()
    }
    val listen = {
        if (VoiceInput.isAvailable(context)) voice.start(language)
        else runCatching { systemRecognizer.launch(VoiceInput.recognizeIntent(language)) }.onFailure { noRecognizer = true }
    }

    LaunchedEffect(allowed, language) { if (allowed) listen() else if (!refused) askForMic.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(state) { (state as? State.Heard)?.let { onHeard(it.alternatives) } }
    DisposableEffect(voice, app) {
        app.voiceSessionActive.value = true
        onDispose {
            app.voiceSessionActive.value = false
            voice.cancel()
        }
    }
    LifecycleResumeEffect(Unit) {
        if (refused && micAllowed()) { refused = false; allowed = true } // Back from the phone's settings.
        onPauseOrDispose { }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        VoicePanel(
            state = when {
                noRecognizer -> State.Problem("This phone has no speech recognition. Install the Google app from the Play Store, then try again.")
                refused -> State.Problem("VoiceVault needs the microphone to hear you.")
                else -> state
            },
            prompt = prompt,
            language = language,
            onLanguage = { app.preferences.voiceLanguage.value = it },
            onMic = { if (state is State.Listening) voice.finish() else if (allowed) listen() else askForMic.launch(Manifest.permission.RECORD_AUDIO) },
            onOpenSettings = if (refused) ({
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }) else null,
        )
    }
}

@Composable
fun VoicePanel(
    state: State,
    prompt: String,
    language: String,
    onLanguage: (String) -> Unit,
    onMic: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
) {
    val listening = state as? State.Listening
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.heightIn(min = 96.dp).semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
            when {
                state is State.Problem -> Text(state.message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                listening != null && listening.text.isNotEmpty() -> Text(listening.text, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (listening != null) "Listening" else "Getting ready", style = MaterialTheme.typography.headlineSmall)
                    Text(prompt, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }

        // The ring grows with the loudness of the voice, which shows that the phone really hears it.
        val ring by animateFloatAsState(if (listening != null) 1f + 0.45f * listening.level else 0.9f, label = "voice level")
        Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(92.dp).graphicsLayer { scaleX = ring; scaleY = ring }
                    .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f), CircleShape),
            )
            MicButton(onMic, size = 80.dp, description = if (listening != null) "Done speaking" else "Try again")
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onOpenSettings != null) TextButton(onOpenSettings) { Text("Open phone settings") }
            LanguageButton(language, onLanguage)
        }
    }
}

@Composable
fun LanguageButton(language: String, onLanguage: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) {
            VaultIcon(R.drawable.ic_translate, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(VOICE_LANGUAGES.find { it.first == language }?.second ?: language)
            VaultIcon(R.drawable.ic_expand_more, "Change language", Modifier.size(20.dp))
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 420.dp), scrollState = rememberScrollState()) {
            VOICE_LANGUAGES.forEach { (tag, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = { open = false; onLanguage(tag) },
                    trailingIcon = if (tag == language) ({ VaultIcon(R.drawable.ic_check, "Selected") }) else null,
                )
            }
        }
    }
}
