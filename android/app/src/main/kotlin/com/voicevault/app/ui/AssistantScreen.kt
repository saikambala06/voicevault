package com.voicevault.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voicevault.app.R
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.AssistantCommand
import com.voicevault.app.data.Folder
import com.voicevault.app.data.VaultFile
import kotlinx.coroutines.launch

private data class ChatLine(val id: Int, val fromUser: Boolean, val text: String)

/** A small voice-and-text command centre for the whole app. */
@Composable
fun AssistantScreen(
    initial: String,
    autoListen: Boolean,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onHome: () -> Unit,
    onSettings: () -> Unit,
    onTransfers: () -> Unit,
    onAddFiles: () -> Unit,
    onFolder: (Folder) -> Unit,
) {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatLine>() }
    var text by rememberSaveable { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var nextId by remember { mutableStateOf(0) }
    var pendingFolder by remember { mutableStateOf<Folder?>(null) }
    var pendingFiles by remember { mutableStateOf<Pair<String, List<VaultFile>>?>(null) }
    var moveTarget by remember { mutableStateOf<Folder?>(null) }

    fun reply(message: String) { messages += ChatLine(nextId++, false, message) }

    fun findFolder(name: String): Folder? {
        val folders = app.vault.folders.value.orEmpty()
        val key = name.trim().lowercase()
        return folders.singleOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            ?: folders.singleOrNull { it.name.lowercase().contains(key) && key.length >= 3 }
    }

    fun execute(command: AssistantCommand, original: String) {
        when (command.action) {
            "search" -> {
                val query = command.query.ifBlank { original }
                if (query.isBlank()) reply("What would you like me to find? Try a name, folder, type or date—or just describe it, like “god photos”.") else onSearch(query)
            }
            "home" -> onHome()
            "back" -> onBack()
            "settings" -> onSettings()
            "transfers" -> onTransfers()
            "add_files" -> onAddFiles()
            "help" -> reply("You can ask me to find any file, photo, video or folder; to create, open or rename a folder; to add files; or to open Settings and check Transfers. Deep search understands meanings too, so “god photos” finds pictures of deities, temples and poojas saved in your vault. I ask before deleting, moving or downloading files.")
            "open_folder" -> {
                val name = command.folderName
                val folder = findFolder(name)
                if (folder != null) onFolder(folder)
                else reply(if (name.isBlank()) "Which folder should I open?" else "I couldn't find a folder called $name.")
            }
            "create_folder" -> {
                val name = command.folderName
                if (name.isBlank()) reply("What should I call the new folder?")
                else scope.launch {
                    try {
                        val folder = app.vault.createFolder(name, null)
                        reply("Created ${folder.name}. Want to open it?")
                    } catch (e: ApiException) { reply(e.message.orEmpty()) }
                }
            }
            "rename_folder" -> {
                val folder = findFolder(command.folderName)
                val name = command.newName
                when {
                    folder == null -> reply(
                        if (command.folderName.isBlank()) "Which folder should I rename? Try: rename folder Trips to Travel."
                        else "I couldn't find a folder called ${command.folderName}. Nothing was changed.",
                    )
                    name.isBlank() -> reply("What should I rename ${folder.name} to? Try: rename folder ${folder.name} to the new name.")
                    else -> scope.launch {
                        try {
                            app.api.renameFolder(folder.id, name)
                            app.vault.changed()
                            reply("Renamed ${folder.name} to $name.")
                        } catch (e: ApiException) { reply(e.message.orEmpty()) }
                    }
                }
            }
            "rename_file" -> {
                val query = command.query.ifBlank { original }
                val name = command.newName
                when {
                    name.isBlank() -> reply("What should the new name be? Try: rename the file to the new name.")
                    query.isBlank() -> reply("Which file do you mean? Nothing was changed.")
                    else -> scope.launch {
                        try {
                            val result = app.api.search(listOf(query))
                            when {
                                result.files.isEmpty() -> reply("I couldn't find a file called “$query”. Nothing was changed.")
                                result.files.size == 1 -> {
                                    app.api.editFile(result.files.first().id, name = name)
                                    app.vault.changed()
                                    reply("Renamed ${result.files.first().name} to $name.")
                                }
                                else -> {
                                    reply("I found ${result.files.size} files with “$query”. Open the one you mean and rename it from its details.")
                                    onSearch(query)
                                }
                            }
                        } catch (e: ApiException) { reply(e.message.orEmpty()) }
                    }
                }
            }
            "delete_folder" -> {
                val folder = findFolder(command.folderName)
                if (folder == null) reply("I couldn't find that folder. Nothing was deleted.") else pendingFolder = folder
            }
            "delete_files", "download_files", "move_files" -> {
                val query = command.query.ifBlank { original }
                if (query.isBlank()) {
                    reply("Which files do you mean? Nothing was changed.")
                } else scope.launch {
                    try {
                        val result = app.api.search(listOf(query))
                        when {
                            result.files.isEmpty() -> reply("I couldn't find matching files. Nothing was changed.")
                            result.files.size == 1 -> {
                                val target = if (command.action == "move_files") findFolder(command.folderName) else null
                                if (command.action == "move_files" && target == null) reply("I found ${result.files.first().name}, but couldn't identify the destination folder. Nothing was moved.")
                                else {
                                    moveTarget = target
                                    pendingFiles = command.action to result.files
                                }
                            }
                            else -> {
                                reply("I found ${result.files.size} matches. Select the exact files in the results; VoiceVault will ask before changing them.")
                                onSearch(query)
                            }
                        }
                    } catch (e: ApiException) { reply(e.message.orEmpty()) }
                }
            }
            else -> reply("I didn't understand that yet. Try saying “find god photos”, “open Settings”, “add files”, or “show transfers”.")
        }
    }

    fun submit(utterance: String) {
        val clean = utterance.trim()
        if (clean.isEmpty() || busy) return
        text = ""
        messages += ChatLine(nextId++, true, clean)
        busy = true
        scope.launch {
            try {
                execute(app.api.interpretCommand(clean), clean)
            } catch (e: ApiException) {
                reply(e.message.orEmpty())
            } finally { busy = false }
        }
    }

    LaunchedEffect(initial, autoListen) {
        if (initial.isNotBlank()) submit(initial) else if (autoListen) listening = true
        if (messages.isEmpty()) reply("Hi, I'm VoiceVault. Ask me to find anything, open a screen, add files, or manage a folder. From anywhere in the app, just say “vault”.")
    }
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        VaultIcon(R.drawable.ic_auto_awesome, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
                        Column {
                            Text("VoiceVault assistant")
                            Text("Say “vault” anywhere in the app", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ask or give a command") },
                    shape = RoundedCornerShape(24.dp),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit(text) }),
                )
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else IconAction(R.drawable.ic_send, "Send", onClick = { submit(text) })
                MicButton({ listening = true }, size = 52.dp)
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (messages.size == 1 && !busy) {
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Spacer(Modifier.size(12.dp))
                Text("Try saying", style = MaterialTheme.typography.titleMedium)
                listOf("Find god photos", "Photos from last week", "Create a folder called Family", "Rename folder Family to Relatives", "Delete beach photos").forEach { example ->
                    Surface(
                        onClick = { submit(example) }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            VaultIcon(R.drawable.ic_auto_awesome, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
                            Text(example, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Text("Deep search understands meanings, not just names—“god photos” finds deities, temples and poojas. Deleting, moving or downloading always asks first.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(messages, key = { it.id }) { message -> ChatBubble(message) }
                if (busy) item { Loading(Modifier.fillMaxWidth()) }
            }
        }
    }

    if (listening) VoiceSheet(
        prompt = "Say a search or app command",
        onHeard = { listening = false; submit(it.first()) },
        onDismiss = { listening = false },
    )

    pendingFolder?.let { folder ->
        ConfirmDialog(
            title = "Delete ${folder.name}?",
            detail = "This removes the folder, every folder inside it, and their files from your vault for good.",
            action = "Delete folder",
            onDismiss = { pendingFolder = null },
            onConfirm = {
                pendingFolder = null
                scope.launch {
                    try {
                        app.api.deleteFolder(folder.id)
                        app.vault.changed()
                        reply("Deleted ${folder.name} and its contents.")
                    } catch (e: ApiException) { reply(e.message.orEmpty()) }
                }
            },
        )
    }

    pendingFiles?.let { (action, files) ->
        val file = files.first()
        val destination = moveTarget
        ConfirmDialog(
            title = when (action) { "delete_files" -> "Delete ${file.name}?"; "download_files" -> "Save ${file.name} to your phone?"; else -> "Move ${file.name}?" },
            detail = when (action) {
                "delete_files" -> "This file will be removed from your vault for good."
                "download_files" -> "I’ll save the original to the matching Pictures, Movies, Music or Downloads folder."
                else -> "I’ll move it into ${destination?.name ?: "the chosen folder"}."
            },
            action = when (action) { "delete_files" -> "Delete"; "download_files" -> "Save to phone"; else -> "Move" },
            onDismiss = { pendingFiles = null; moveTarget = null },
            onConfirm = {
                pendingFiles = null
                scope.launch {
                    try {
                        when (action) {
                            "delete_files" -> { app.api.deleteFiles(files.map { it.id }); app.vault.changed(); reply("Deleted ${file.name}.") }
                            "download_files" -> { app.download(files); reply("Saving ${file.name} to your phone.") }
                            "move_files" -> {
                                if (destination != null) {
                                    app.api.moveFiles(files.map { it.id }, destination.id)
                                    app.vault.changed()
                                    reply("Moved ${file.name} to ${destination.name}.")
                                }
                            }
                        }
                    } catch (e: ApiException) { reply(e.message.orEmpty()) }
                    finally { moveTarget = null }
                }
            },
        )
    }
}

@Composable
private fun ChatBubble(message: ChatLine) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (message.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(0.88f),
        ) {
            Text(
                message.text,
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = if (message.fromUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
