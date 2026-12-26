package com.voicevault.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.voicevault.app.R
import com.voicevault.app.data.Gallery
import com.voicevault.app.transfer.PhoneFiles
import kotlinx.coroutines.launch

/** The phone's photos and videos. Tap to choose as many as you like. */
@Composable
fun GalleryScreen(onBack: () -> Unit, onPicked: () -> Unit) {
    val app = vaultApp()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(app.gallery.access()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<Gallery.Item>?>(null) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var reload by remember { mutableIntStateOf(0) }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        access = app.gallery.access()
        reload++
    }
    val systemPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            app.picked.value = uris.map { app.phoneFiles.describe(it) }
            onPicked()
        }
    }
    LaunchedEffect(Unit) { if (access == Gallery.Access.NONE && !asked) ask.launch(Gallery.permissions()) }
    LaunchedEffect(access, reload) { if (access != Gallery.Access.NONE) items = app.gallery.items() }
    LifecycleResumeEffect(Unit) {
        access = app.gallery.access() // It may have been changed in the phone's settings.
        reload++
        onPauseOrDispose { }
    }

    val all = items
    val shown = all.orEmpty().filter { album == null || it.album == album }
    fun use() {
        app.picked.value = all.orEmpty().filter { it.uri.toString() in chosen }.map { PhoneFiles.Description(it.uri, it.name, it.size, it.mime, lasting = true) }
        onPicked()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (chosen.isEmpty()) "Photos and videos" else "${chosen.size} selected") },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
                actions = {
                    if (chosen.isNotEmpty()) IconAction(R.drawable.ic_close, "Clear selection") { chosen = emptyList() }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (chosen.isNotEmpty()) {
                Button(::use, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).heightIn(min = 52.dp)) {
                    Text("Next", style = MaterialTheme.typography.titleMedium)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            if (access == Gallery.Access.NONE) {
                if (asked) {
                    Message(
                        R.drawable.ic_photo_library, "Allow access to your photos",
                        detail = "VoiceVault can then save the originals, with the place and time they were taken.",
                        action = "Open phone settings",
                        onAction = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
                    )
                    TextButton({ systemPicker.launch(PickVisualMediaRequest()) }, Modifier.align(Alignment.CenterHorizontally)) { Text("Choose without allowing access") }
                }
                return@Column
            }
            if (access == Gallery.Access.SOME) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Showing only the photos you allowed", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ ask.launch(Gallery.permissions()) }) { Text("Allow more") }
                }
            }
            if (all == null) {
                Loading()
                return@Column
            }
            val albums = remember(all) { all.groupingBy { it.album }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
            if (albums.size > 1) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(album == null, { album = null }, { Text("All") }) }
                    items(albums) { name -> FilterChip(album == name, { album = name }, { Text(name) }) }
                }
            }
            if (all.isEmpty()) {
                Message(R.drawable.ic_photo_library, "No photos or videos here yet")
                return@Column
            }
            LazyVerticalGrid(
                GridCells.Adaptive(96.dp),
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = padding.calculateBottomPadding() + 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(shown, key = { it.uri.toString() }) { item ->
                    val id = item.uri.toString()
                    GalleryTile(item, id in chosen) { chosen = if (id in chosen) chosen - id else chosen + id }
                }
            }
        }
    }
}

@Composable
private fun GalleryTile(item: Gallery.Item, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val kind = if (item.isVideo) "Video" else "Photo"
    Box(
        Modifier.aspectRatio(1f).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$kind ${item.name}"; this.selected = selected },
    ) {
        AsyncImage(item, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        item.durationMs?.let {
            Text(
                formatDuration(it),
                Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall,
            )
        }
        if (selected) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)).border(3.dp, MaterialTheme.colorScheme.primary, shape).padding(6.dp)) {
                VaultIcon(R.drawable.ic_check_circle, null, Modifier.size(24.dp).background(MaterialTheme.colorScheme.onPrimary, CircleShape), MaterialTheme.colorScheme.primary)
            }
        }
    }
}
