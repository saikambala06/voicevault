package com.voicevault.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.voicevault.app.R
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.Health
import com.voicevault.app.data.cleanServerAddress
import kotlinx.coroutines.launch

@Composable
private fun StartPage(title: String, detail: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
                VaultIcon(R.drawable.ic_mark, null, Modifier.size(44.dp), androidx.compose.ui.graphics.Color.Unspecified)
            }
            Spacer(Modifier.height(4.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun BusyButton(text: String, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled && !busy) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** First launch: where is the vault? */
@Composable
fun ConnectScreen() {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun connect() {
        val server = cleanServerAddress(address)
        if (server == null) {
            problem = "Enter an address like my-vault.vercel.app"
            return
        }
        busy = true
        scope.launch {
            try {
                app.api.health(server)
                app.session.connect(server)
            } catch (e: ApiException) {
                problem = e.message
            } finally {
                busy = false
            }
        }
    }

    StartPage("Connect to your vault", "Enter the address of your VoiceVault server. Vercel shows it after you deploy.") {
        OutlinedTextField(
            value = address,
            onValueChange = { address = it; problem = null },
            label = { Text("Server address") },
            placeholder = { Text("my-vault.vercel.app") },
            singleLine = true,
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Go),
            keyboardActions = KeyboardActions { connect() },
            modifier = Modifier.fillMaxWidth(),
        )
        BusyButton("Connect", busy, address.isNotBlank(), ::connect)
    }
}

/** Signs in, or creates the first account on a new server. */
@Composable
fun SignInScreen(server: String) {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    var health by remember(server) { mutableStateOf<Health?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(server, attempt) {
        try {
            health = app.api.health(server)
            problem = null
        } catch (e: ApiException) {
            problem = e.message
        }
    }

    val state = health
    val host = server.substringAfter("://")
    if (state == null || !state.ready) {
        if (state == null && problem == null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        StartPage(if (state == null) "Can't reach your vault" else "Your server needs one more step", state?.help ?: problem!!) {
            Text(host, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BusyButton("Try again", busy = false, enabled = true) { health = null; problem = null; attempt++ }
            TextButton({ app.signOut(forgetServer = true) }) { Text("Use a different server") }
        }
        return
    }

    val isFirst = !state.hasOwner
    val signUp = isFirst || creating
    val ready = email.isNotBlank() && password.isNotEmpty()

    fun submit() {
        if (!ready || busy) return
        busy = true
        scope.launch {
            try {
                val signedIn = if (signUp) app.api.register(name.trim(), email.trim(), password) else app.api.signIn(email.trim(), password)
                app.session.signIn(signedIn.token, signedIn.user)
            } catch (e: ApiException) {
                problem = e.message
            } finally {
                busy = false
            }
        }
    }

    StartPage(
        title = if (isFirst) "Create your vault" else if (signUp) "Create an account" else "Sign in",
        detail = if (isFirst) "This is a new server. The first account owns the vault, and nobody else can join unless you allow it." else host,
    ) {
        if (signUp) {
            OutlinedTextField(
                name, { name = it }, label = { Text("Your name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.PersonFullName },
            )
        }
        OutlinedTextField(
            email, { email = it; problem = null }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentType = if (signUp) ContentType.NewUsername else ContentType.Username },
        )
        PasswordField(
            password, { password = it; problem = null }, "Password", isNew = signUp, problem = problem,
            hint = if (signUp) "At least 8 characters. There is no reset by email, so keep it somewhere safe." else null,
            onDone = ::submit,
        )
        BusyButton(if (signUp) "Create account" else "Sign in", busy, ready, ::submit)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (!isFirst && (state.signupsOpen || creating)) {
                TextButton({ creating = !creating; problem = null }) { Text(if (creating) "I have an account" else "Create an account") }
            }
            TextButton({ app.signOut(forgetServer = true) }) { Text("Use a different server") }
        }
    }
}

@Composable
fun PasswordField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    isNew: Boolean = false,
    problem: String? = null,
    hint: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    var visible by remember { mutableStateOf(false) }
    val below = problem ?: hint
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        singleLine = true,
        isError = problem != null,
        supportingText = below?.let { { Text(it) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconAction(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility, if (visible) "Hide password" else "Show password") { visible = !visible }
        },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().semantics { contentType = if (isNew) ContentType.NewPassword else ContentType.Password },
    )
}
