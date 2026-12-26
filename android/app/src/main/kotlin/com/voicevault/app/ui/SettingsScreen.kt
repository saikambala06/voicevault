package com.voicevault.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voicevault.app.BuildConfig
import com.voicevault.app.R
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.Me
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    val session by app.session.state.collectAsStateWithLifecycle()
    val language by app.preferences.voiceLanguage.flow.collectAsStateWithLifecycle()
    val wifiOnly by app.preferences.wifiOnly.flow.collectAsStateWithLifecycle()
    val wakeWord by app.preferences.wakeWord.flow.collectAsStateWithLifecycle()
    val requestMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) app.preferences.wakeWord.value = true
        else app.say("Allow the microphone so saying “vault” can open the assistant.")
    }
    var me by remember { mutableStateOf<Me?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var copies by remember { mutableLongStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var changingPassword by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        copies = withContext(Dispatchers.IO) { app.originals.sizeOnPhone() }
        try {
            me = app.api.me()
            problem = null
        } catch (e: ApiException) {
            problem = e.message
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Group("Voice")
            Setting("Language you speak", "Used for voice search and spoken descriptions") { LanguageButton(language) { app.preferences.voiceLanguage.value = it } }
            Toggle("Say “vault” to open the assistant", "While the app is open, saying vault, hey vault or hey VoiceVault opens the assistant, like OK Google. Anything said after the phrase becomes the command. Android speech recognition may use battery or network, and the microphone permission is needed.", wakeWord) { enabled ->
                if (enabled) requestMicrophone.launch(android.Manifest.permission.RECORD_AUDIO)
                else app.preferences.wakeWord.value = false
            }

            Group("Saving")
            Toggle("Only on Wi-Fi", "Wait for Wi-Fi before saving or downloading files", wifiOnly) {
                app.preferences.wifiOnly.value = it
                app.restartTransfers()
            }

            Group("Storage")
            val details = me
            if (details == null) {
                Setting(if (problem == null) "Loading" else "Can't reach your vault", problem)
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                    val limit = details.limitBytes
                    Text(
                        if (limit == null) "${formatSize(details.usedBytes)} in your vault" else "${formatSize(details.usedBytes)} of ${formatSize(limit)} used",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (limit != null) LinearProgressIndicator({ (details.usedBytes.toFloat() / limit).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    Text(files(details.fileCount), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (copies > 0) {
                Setting("Copies on this phone", "${formatSize(copies)}, kept so files you opened open faster") {
                    TextButton({ scope.launch { withContext(Dispatchers.IO) { app.originals.clear() }; refresh++ } }) { Text("Remove") }
                }
            }

            Group("Account")
            session.account?.let { Setting(it.name, it.email) }
            Setting("Change password", "Signs out your other phones", onClick = { changingPassword = true })
            if (details != null && details.user.isOwner) {
                Toggle("Let others create accounts", "Each person gets their own private vault on your server", details.signupsOpen) { open ->
                    scope.launch {
                        try {
                            app.api.allowSignups(open)
                            me = details.copy(signupsOpen = open)
                        } catch (e: ApiException) {
                            app.say(e.message.orEmpty())
                        }
                    }
                }
            }
            Setting("Sign out", session.server?.substringAfter("://"), onClick = { signingOut = true })

            Spacer(Modifier.height(24.dp))
            Text("VoiceVault ${BuildConfig.VERSION_NAME}", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (changingPassword) ChangePasswordDialog { changingPassword = false }
    if (signingOut) {
        val waiting = app.transfers.items.collectAsStateWithLifecycle().value.count { it.isOpen && it.isUpload }
        ConfirmDialog(
            title = "Sign out?",
            detail = if (waiting == 0) "Your files stay safe in your vault." else "${files(waiting)} not saved yet will be cancelled. Everything already in your vault stays safe.",
            action = "Sign out",
            onConfirm = { app.signOut() },
            onDismiss = { signingOut = false },
        )
    }
}

@Composable
private fun Group(title: String) =
    Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Setting(title: String, detail: String?, onClick: (() -> Unit)? = null, control: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        control()
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun ChangePasswordDialog(onDismiss: () -> Unit) {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(current, { current = it; problem = null }, "Current password", imeAction = ImeAction.Next)
                PasswordField(new, { new = it; problem = null }, "New password", isNew = true, problem = problem, hint = "At least 8 characters")
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && current.isNotEmpty() && new.length >= 8, onClick = {
                busy = true
                scope.launch {
                    try {
                        val signedIn = app.api.changePassword(current, new)
                        app.session.signIn(signedIn.token, signedIn.user)
                        app.say("Password changed")
                        onDismiss()
                    } catch (e: ApiException) {
                        problem = e.message
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Change") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
