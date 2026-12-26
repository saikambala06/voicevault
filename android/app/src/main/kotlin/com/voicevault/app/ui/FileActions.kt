package com.voicevault.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.voicevault.app.VaultApp
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.VaultFile
import com.voicevault.app.data.pathOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Everything that can be done with a file or a selection of files, with the dialogs that go with it. */
@Stable
class FileActions(private val app: VaultApp, private val context: Context, private val scope: CoroutineScope) {
    private sealed interface Dialog {
        class Move(val files: List<VaultFile>) : Dialog
        class Delete(val files: List<VaultFile>) : Dialog
        class Rename(val file: VaultFile) : Dialog
        class Note(val file: VaultFile) : Dialog
        class Details(val file: VaultFile) : Dialog
        class Fetching(val files: List<VaultFile>) : Dialog
    }

    private var dialog by mutableStateOf<Dialog?>(null)
    private var progress by mutableFloatStateOf(0f)
    private var fetching: Job? = null
    private var waitingForStorage = emptyList<VaultFile>()
    private lateinit var askForStorage: () -> Unit
    private lateinit var done: () -> Unit

    fun move(files: List<VaultFile>) { dialog = Dialog.Move(files) }
    fun delete(files: List<VaultFile>) { dialog = Dialog.Delete(files) }
    fun rename(file: VaultFile) { dialog = Dialog.Rename(file) }
    fun editNote(file: VaultFile) { dialog = Dialog.Note(file) }
    fun showDetails(file: VaultFile) { dialog = Dialog.Details(file) }

    /** Saves the originals in the phone's gallery or Downloads. */
    fun download(files: List<VaultFile>) {
        val needsPermission = Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            waitingForStorage = files
            askForStorage()
            return
        }
        app.download(files)
        app.say(if (files.size == 1) "Saving to your phone" else "Saving ${files.size} files to your phone")
        done()
    }

    /** Sends the originals themselves to another app, not a smaller copy. */
    fun share(files: List<VaultFile>) = withOriginals(files) { uris ->
        val types = files.map { it.mime }.distinct()
        val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null))
        done()
    }

    fun openWith(file: VaultFile) = withOriginals(listOf(file)) { (uri) ->
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            app.say("No app on this phone can open ${file.name}")
        }
    }

    private fun withOriginals(files: List<VaultFile>, use: (List<Uri>) -> Unit) {
        if (files.isEmpty()) return
        val total = files.sumOf { it.size }.coerceAtLeast(1)
        val ids = files.map { it.id }.toSet()
        progress = 0f
        if (files.any { app.originals.cached(it) == null }) dialog = Dialog.Fetching(files)
        fetching = scope.launch {
            try {
                var before = 0L
                val uris = files.map { file ->
                    val copy = app.originals.get(file, keep = ids) { progress = (before + it).toFloat() / total }
                    before += file.size
                    app.originals.shareableUri(copy)
                }
                dialog = null
                use(uris)
            } catch (e: ApiException) {
                app.say(e.message.orEmpty())
            } catch (_: java.io.IOException) {
                app.say("There isn't enough space on the phone.")
            } finally {
                if (dialog is Dialog.Fetching) dialog = null
            }
        }
    }

    /** Runs a change on the server and returns the problem, if any. */
    private suspend fun attempt(change: suspend () -> Unit): String? = try {
        change()
        app.vault.changed()
        null
    } catch (e: ApiException) {
        e.message
    }

    @Composable
    fun Host(onDone: () -> Unit) {
        done = onDone
        val storagePermission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
            if (granted) download(waitingForStorage) else app.say("Allow storage access to save files to your phone.")
        }
        askForStorage = { storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
        val close = { dialog = null }

        when (val open = dialog) {
            null -> Unit
            is Dialog.Move -> FolderPicker("Move to", open.files.map { it.folderId }.distinct().singleOrNull(), onDismiss = close, onPick = { folder ->
                close()
                scope.launch {
                    app.say(attempt { app.api.moveFiles(open.files.map { it.id }, folder.id) } ?: "Moved to ${folder.name}")
                    done()
                }
            })
            is Dialog.Delete -> ConfirmDialog(
                title = if (open.files.size == 1) "Delete this file?" else "Delete ${open.files.size} files?",
                detail = if (open.files.size == 1) "${open.files[0].name} will be removed from your vault for good." else "They will be removed from your vault for good.",
                action = "Delete",
                onDismiss = close,
                onConfirm = {
                    scope.launch {
                        val problem = attempt { app.api.deleteFiles(open.files.map { it.id }) }
                        app.say(problem ?: if (open.files.size == 1) "Deleted" else "Deleted ${open.files.size} files")
                        done()
                    }
                },
            )
            is Dialog.Rename -> TextDialog("Rename", "File name", "Rename", initial = open.file.name, onDismiss = close, onSubmit = { name -> attempt { app.api.editFile(open.file.id, name = name) } })
            is Dialog.Note -> TextDialog(
                "Description", "Words you'd search for", "Save", initial = open.file.note, withVoice = true, allowEmpty = true, onDismiss = close,
                onSubmit = { note -> attempt { app.api.editFile(open.file.id, note = note) } },
            )
            is Dialog.Details -> DetailsDialog(open.file, close)
            is Dialog.Fetching -> AlertDialog(
                onDismissRequest = {},
                title = { Text(if (open.files.size == 1) "Getting the original" else "Getting ${open.files.size} originals") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                        Text(formatSize(open.files.sumOf { it.size }), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = { TextButton({ fetching?.cancel() }) { Text("Cancel") } },
            )
        }
    }

    @Composable
    private fun DetailsDialog(file: VaultFile, onDismiss: () -> Unit) {
        val folder = app.vault.folders.value.orEmpty().pathOf(file.folderId).joinToString(" / ") { it.name }.ifEmpty { "None" }
        val rows = listOfNotNull(
            "Folder" to folder,
            "Size" to "${formatSize(file.size)} (${"%,d".format(file.size)} bytes)",
            if (file.width != null && file.height != null) "Dimensions" to "${file.width} × ${file.height}" else null,
            file.durationMs?.let { "Length" to formatDuration(it) },
            "Type" to file.mime,
            file.takenTime?.let { "Taken" to formatDateTime(it) },
            "Saved" to formatDateTime(file.savedTime),
            file.note.ifEmpty { null }?.let { "Description" to it },
        )
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(file.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    rows.forEach { (label, value) ->
                        Column {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onDismiss) { Text("Close") } },
        )
    }
}

@Composable
fun rememberFileActions(): FileActions {
    val app = vaultApp()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context) { FileActions(app, context, scope) }
}
