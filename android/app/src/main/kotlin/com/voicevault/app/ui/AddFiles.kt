package com.voicevault.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.voicevault.app.R
import com.voicevault.app.data.FileKind
import com.voicevault.app.data.Folder
import com.voicevault.app.transfer.PhoneFiles
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Asks what to save: gallery, any file, or something new from the camera. */
@Composable
fun AddSheet(onGallery: () -> Unit, onPicked: () -> Unit, onDismiss: () -> Unit) {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    // Kept across restarts, because Android may close the app while the camera is open.
    var shot by rememberSaveable { mutableStateOf<String?>(null) }

    fun picked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            app.picked.value = uris.map { app.phoneFiles.describe(it) }
            onPicked()
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked(it) }
    val takeShot = { ok: Boolean ->
        val file = shot?.let(::File)
        shot = null
        if (ok && file != null && file.length() > 0) picked(listOf(file.toUri())) else file?.parentFile?.deleteRecursively()
        Unit
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), takeShot)
    val video = rememberLauncherForActivityResult(BestQualityVideo(), takeShot)

    fun newShot(name: String, extension: String): Uri {
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))
        val file = File(app.phoneFiles.newInboxFolder(), "$name $time.$extension")
        shot = file.path
        return app.originals.shareableUri(file)
    }
    fun open(action: () -> Unit) = try { action() } catch (_: ActivityNotFoundException) { app.say("This phone has no app for that.") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 16.dp)) {
            AddOption(R.drawable.ic_photo_library, "Photos and videos", "From this phone's gallery", onGallery)
            AddOption(R.drawable.ic_upload_file, "Any file", "PDF, Word, music, ZIP and everything else") { open { files.launch(arrayOf("*/*")) } }
            AddOption(R.drawable.ic_photo_camera, "Take a photo", "Goes straight to your vault") { open { photo.launch(newShot("Photo", "jpg")) } }
            AddOption(R.drawable.ic_videocam, "Record a video", "Goes straight to your vault") { open { video.launch(newShot("Video", "mp4")) } }
        }
    }
}

private class BestQualityVideo : ActivityResultContracts.CaptureVideo() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
}

@Composable
private fun AddOption(icon: Int, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VaultIcon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun kindOf(mime: String) = when (mime.substringBefore('/')) {
    "image" -> FileKind.IMAGE
    "video" -> FileKind.VIDEO
    "audio" -> FileKind.AUDIO
    "text" -> FileKind.DOCUMENT
    else -> if (mime == "application/pdf" || "document" in mime || "sheet" in mime || "presentation" in mime) FileKind.DOCUMENT else FileKind.OTHER
}

/** The folder offered first: the one that is open, the one used last, or the best match for the type of file. */
internal fun suggestFolder(folders: List<Folder>, openId: String?, lastId: String, mimes: List<String>): Folder? {
    folders.find { it.id == openId }?.let { return it }
    folders.find { it.id == lastId }?.let { return it }
    val name = when (mimes.map(::kindOf).distinct().singleOrNull()) {
        FileKind.IMAGE -> "Photos"
        FileKind.VIDEO -> "Videos"
        else -> "Documents"
    }
    return folders.find { it.parentId == null && it.name == name } ?: folders.firstOrNull { it.parentId == null }
}

/** The last step before saving: check the files, choose the folder, and say what they are. */
@Composable
fun SaveScreen(openFolderId: String?, onBack: () -> Unit, onSaved: () -> Unit) {
    val app = vaultApp()
    val picked by app.picked.collectAsStateWithLifecycle()
    val folders by app.vault.folders.collectAsStateWithLifecycle()
    var chosenId by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var choosing by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    val folder = folders.orEmpty().let { all -> all.find { it.id == chosenId } ?: suggestFolder(all, openFolderId, app.preferences.lastFolder.value, picked.map { it.mime }) }

    var sawFiles by remember { mutableStateOf(false) }
    LaunchedEffect(picked) { if (picked.isNotEmpty()) sawFiles = true else if (!sawFiles) onBack() }

    fun leave() {
        // Camera shots that were not saved would otherwise stay on the phone forever.
        picked.filter { it.uri.scheme == "file" }.forEach { app.phoneFiles.release(it.uri, isOurCopy = true) }
        app.picked.value = emptyList()
        onBack()
    }
    fun save(into: Folder) {
        app.preferences.lastFolder.value = into.id
        app.save(picked, into, note.text.trim())
        app.say(if (picked.size == 1) "Saving to ${into.name}" else "Saving ${picked.size} files to ${into.name}")
        app.picked.value = emptyList()
        onSaved()
    }
    val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { folder?.let(::save) }
    BackHandler(onBack = ::leave)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (picked.size == 1) "Save 1 file" else "Save ${picked.size} files") },
                navigationIcon = { IconAction(R.drawable.ic_close, "Cancel", onClick = ::leave) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Button(
                onClick = { if (Build.VERSION.SDK_INT >= 33) askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else folder?.let(::save) },
                enabled = folder != null && picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp).heightIn(min = 52.dp),
            ) {
                val total = picked.sumOf { maxOf(it.size, 0) }
                Text(if (total > 0) "Save  ·  ${formatSize(total)}" else "Save", style = MaterialTheme.typography.titleMedium)
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(picked, key = { it.uri.toString() }) { file ->
                    PickedFile(file, canRemove = picked.size > 1) {
                        app.picked.value = picked - file
                        if (file.uri.scheme == "file") app.phoneFiles.release(file.uri, isOurCopy = true)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LocationNotice(picked)
                Text("Folder", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                Surface(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        VaultIcon(R.drawable.ic_folder, null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary)
                        Text(folder?.name ?: "Choose a folder", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text("Description", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Words you'd search for") },
                    placeholder = { Text("Goa trip, Amma's birthday") },
                    supportingText = { Text("Optional. Voice search finds these words, whatever the file is called.") },
                    trailingIcon = { IconAction(R.drawable.ic_mic, "Speak the description") { listening = true } },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    if (choosing) FolderPicker("Save in", folder?.id, onPick = { chosenId = it.id; choosing = false }, onDismiss = { choosing = false })
    if (listening) VoiceSheet("Say what these files are", onHeard = { note = appendSpoken(note.text, it.first()); listening = false }, onDismiss = { listening = false })
}

/** Without this permission Android removes the place from photos, and the copy would not be a true original. */
@Composable
private fun LocationNotice(files: List<PhoneFiles.Description>) {
    val app = vaultApp()
    var allowed by remember { mutableStateOf(app.phoneFiles.canReadLocation()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    if (allowed || Build.VERSION.SDK_INT < 29 || files.none { it.uri.scheme != "file" && kindOf(it.mime) in setOf(FileKind.IMAGE, FileKind.VIDEO) }) return
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Android will leave out where these were taken.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton({ ask.launch(Manifest.permission.ACCESS_MEDIA_LOCATION) }) { Text("Keep places") }
        }
    }
}

@Composable
private fun PickedFile(file: PhoneFiles.Description, canRemove: Boolean, onRemove: () -> Unit) {
    val kind = kindOf(file.mime)
    Column(Modifier.width(112.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(112.dp).clip(RoundedCornerShape(12.dp))) {
            Surface(Modifier.fillMaxSize(), color = kind.color.copy(alpha = 0.14f)) { Box(contentAlignment = Alignment.Center) { VaultIcon(kind.icon, null, Modifier.size(32.dp), kind.color) } }
            if (kind == FileKind.IMAGE || kind == FileKind.VIDEO) AsyncImage(file.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (canRemove) {
                Surface(onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp), shape = CircleShape, color = Color.Black.copy(alpha = 0.6f), contentColor = Color.White) {
                    VaultIcon(R.drawable.ic_close, "Remove ${file.name}", Modifier.padding(6.dp))
                }
            }
        }
        Text(file.name, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(formatSize(file.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
