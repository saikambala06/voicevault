package com.voicevault.app.ui

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.voicevault.app.R
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.FileKind
import com.voicevault.app.data.VaultDataSource
import com.voicevault.app.data.VaultFile
import java.io.File
import java.io.IOException
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.ZoomSpec

/** Shows the originals, one per page. Always dark, so colours in photos look right. */
@Composable
fun ViewerScreen(fileId: String, onBack: () -> Unit) {
    val app = vaultApp()
    var files by remember { mutableStateOf(app.viewing.takeIf { list -> list.any { it.id == fileId } }.orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val revision by app.vault.revision.collectAsStateWithLifecycle()

    // After Android restarted the app the list is gone, but the file itself can still be shown.
    LaunchedEffect(fileId) {
        if (files.isEmpty()) try { files = listOf(app.api.file(fileId)) } catch (e: ApiException) { problem = e.message }
    }

    VaultTheme(dark = true) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (files.isEmpty()) {
                if (problem == null) Loading(Modifier.align(Alignment.Center))
                else Message(R.drawable.ic_error, "Can't open this file", Modifier.align(Alignment.Center), detail = problem, action = "Back", onAction = onBack)
                return@Box
            }
            val pager = rememberPagerState(files.indexOfFirst { it.id == fileId }.coerceAtLeast(0)) { files.size }
            val file = files[pager.currentPage.coerceAtMost(files.lastIndex)]
            val actions = rememberFileActions()

            // Follow renames, new descriptions, moves and deletions made from this screen.
            var seen by remember { mutableIntStateOf(revision) }
            LaunchedEffect(revision) {
                if (revision == seen) return@LaunchedEffect
                seen = revision
                val fresh = try { app.api.file(file.id) } catch (e: ApiException) { if (e.status == 404) null else return@LaunchedEffect }
                files = if (fresh == null) files.filter { it.id != file.id } else files.map { if (it.id == fresh.id) fresh else it }
                app.viewing = files
                if (files.isEmpty()) onBack()
            }

            HorizontalPager(pager, Modifier.fillMaxSize(), key = { files.getOrNull(it)?.id ?: it }) { page ->
                val item = files.getOrNull(page) ?: return@HorizontalPager
                val isCurrent = page == pager.settledPage
                when (item.kind) {
                    FileKind.IMAGE -> PhotoPage(item, isCurrent, actions)
                    FileKind.VIDEO, FileKind.AUDIO -> MediaPage(item, isCurrent, actions)
                    else -> DocumentPage(item, actions)
                }
            }
            ViewerBar(file, actions, onBack)
            if (file.note.isNotEmpty() && file.kind == FileKind.IMAGE) {
                Text(
                    file.note,
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).navigationBarsPadding().padding(16.dp),
                    color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            actions.Host(onDone = {})
        }
    }
}

@Composable
private fun ViewerBar(file: VaultFile, actions: FileActions, onBack: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text("${formatDate(file.takenTime ?: file.savedTime)}  ·  ${formatSize(file.size)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
        actions = {
            IconAction(R.drawable.ic_share, "Share") { actions.share(listOf(file)) }
            IconAction(R.drawable.ic_download, "Save to phone") { actions.download(listOf(file)) }
            Box {
                IconAction(R.drawable.ic_more_vert, "More") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    val option = @Composable { icon: Int, label: String, action: () -> Unit ->
                        DropdownMenuItem({ Text(label) }, { menu = false; action() }, leadingIcon = { VaultIcon(icon, null) })
                    }
                    option(R.drawable.ic_mic, if (file.note.isEmpty()) "Add description" else "Edit description") { actions.editNote(file) }
                    option(R.drawable.ic_edit, "Rename") { actions.rename(file) }
                    option(R.drawable.ic_drive_file_move, "Move to folder") { actions.move(listOf(file)) }
                    option(R.drawable.ic_open_in_new, "Open in another app") { actions.openWith(file) }
                    option(R.drawable.ic_info, "Details") { actions.showDetails(file) }
                    option(R.drawable.ic_delete, "Delete") { actions.delete(listOf(file)) }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black.copy(alpha = 0.5f)),
    )
}

/** Shows the preview at once, then swaps in the full original, which can be zoomed down to single pixels. */
@Composable
private fun PhotoPage(file: VaultFile, isCurrent: Boolean, actions: FileActions) {
    val app = vaultApp()
    var original by remember(file.id) { mutableStateOf<File?>(null) }
    var problem by remember(file.id) { mutableStateOf<String?>(null) }
    var progress by remember(file.id) { mutableFloatStateOf(0f) }
    var attempt by remember { mutableIntStateOf(0) }
    var unreadable by remember(file.id) { mutableStateOf(false) }

    LaunchedEffect(file.id, isCurrent, attempt) {
        if (!isCurrent || original != null) return@LaunchedEffect
        try {
            original = app.originals.get(file) { progress = it.toFloat() / file.size.coerceAtLeast(1) }
        } catch (e: ApiException) {
            problem = e.message
        } catch (_: IOException) {
            problem = "There isn't enough space on the phone to open this."
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val copy = original
        if (unreadable) {
            DocumentPage(file, actions)
        } else if (copy != null) {
            val zoom = rememberZoomableState(ZoomSpec(maxZoomFactor = 6f))
            ZoomableAsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(copy).listener(onError = { _, _ -> unreadable = true }).build(),
                contentDescription = file.name,
                state = rememberZoomableImageState(zoom),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            if (file.hasThumb) AsyncImage(app.api.thumbUrl(file), file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val failure = problem
                if (failure == null) {
                    LinearProgressIndicator({ progress }, Modifier.widthIn(max = 200.dp), trackColor = Color.White.copy(alpha = 0.25f), color = Color.White)
                } else {
                    Text(failure, Modifier.padding(horizontal = 32.dp), color = Color.White, textAlign = TextAlign.Center)
                    TextButton({ problem = null; attempt++ }) { Text("Load the original") }
                }
            }
        }
    }
}

/** Streams the original video or sound, so long recordings start without a full download. */
@OptIn(UnstableApi::class)
@Composable
private fun MediaPage(file: VaultFile, isCurrent: Boolean, actions: FileActions) {
    val app = vaultApp()
    val context = LocalContext.current
    if (!isCurrent) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (file.hasThumb) AsyncImage(app.api.thumbUrl(file), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        return
    }
    var problem by remember(file.id) { mutableStateOf<PlaybackException?>(null) }
    val player = remember(file.id) {
        val source = ProgressiveMediaSource.Factory(VaultDataSource.Factory(app.api)).createMediaSource(MediaItem.fromUri(VaultDataSource.uriFor(file)))
        ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true)
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { problem = error }
            })
            setMediaSource(source)
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleStartEffect(player) { onStopOrDispose { player.pause() } }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val failure = problem
        if (failure != null) {
            val offline = failure.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_UNSPECIFIED + 99
            Message(
                if (offline) R.drawable.ic_wifi else file.kind.icon,
                if (offline) "The connection was interrupted" else "This phone can't play this format",
                detail = if (offline) null else "The original is safe. You can save it to your phone or open it in another app.",
                action = if (offline) "Try again" else "Open in another app",
                onAction = { if (offline) { problem = null; player.prepare() } else actions.openWith(file) },
            )
            return@Box
        }
        if (file.kind == FileKind.AUDIO) Preview(file, Modifier.size(220.dp).clip(RoundedCornerShape(28.dp)), iconSize = 88.dp)
        AndroidView(
            factory = { (LayoutInflater.from(it).inflate(R.layout.player, null) as PlayerView) },
            update = {
                it.player = player
                if (file.kind == FileKind.AUDIO) { it.controllerShowTimeoutMs = 0; it.controllerHideOnTouch = false; it.showController() }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
        )
    }
}

@Composable
private fun DocumentPage(file: VaultFile, actions: FileActions) {
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Preview(file, Modifier.size(width = 200.dp, height = if (file.hasThumb) 260.dp else 200.dp).clip(RoundedCornerShape(20.dp)), iconSize = 72.dp)
        Text(file.name, style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
        if (file.note.isNotEmpty()) Text(file.note, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Button({ actions.openWith(file) }) { Text("Open") }
    }
}
