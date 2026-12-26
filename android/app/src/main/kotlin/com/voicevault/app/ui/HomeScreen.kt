package com.voicevault.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicevault.app.R
import com.voicevault.app.data.Folder
import com.voicevault.app.data.SortOrder
import com.voicevault.app.data.VaultFile
import com.voicevault.app.transfer.Transfer

const val SPEAK_PROMPT = "Try \"photos from last week\" or \"Goa videos\""
private const val RECENT_COUNT = 30

@Composable
fun HomeScreen(
    onFolder: (Folder) -> Unit,
    onAllFiles: () -> Unit,
    onFile: (VaultFile, List<VaultFile>) -> Unit,
    onType: () -> Unit,
    onSpoken: (List<String>) -> Unit,
    onAdd: () -> Unit,
    onTransfers: () -> Unit,
    onSettings: () -> Unit,
) {
    val app = vaultApp()
    val model = viewModel { FilesModel(app, fixedSort = SortOrder.NEWEST) }
    val state by model.state.collectAsStateWithLifecycle()
    val folders by app.vault.folders.collectAsStateWithLifecycle()
    val problem by app.vault.problem.collectAsStateWithLifecycle()
    val recent = state.files.take(RECENT_COUNT)
    val selection = rememberSelection()
    val actions = rememberFileActions()
    var creatingFolder by remember { mutableStateOf(false) }
    BackHandler(selection.isActive) { selection.clear() }

    Scaffold(
        topBar = {
            if (selection.isActive) SelectionBar(selection, recent, actions)
            else TopAppBar(
                title = { Text("VoiceVault") },
                actions = {
                    TransfersButton(onTransfers)
                    IconAction(R.drawable.ic_settings, "Settings", onClick = onSettings)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = { if (!selection.isActive) ActionRow(onAdd, onSpoken) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        PullToRefreshBox(state.refreshing, model::refresh, Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                contentPadding = PaddingValues(start = GridMargin, end = GridMargin, bottom = padding.calculateBottomPadding() + 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                wide { AssistantHero(onType) }
                val failure = problem
                if (folders == null) {
                    wide {
                        if (failure == null) Loading()
                        else Message(R.drawable.ic_error, "Can't load your vault", detail = failure, action = "Try again", onAction = model::refresh)
                    }
                    return@LazyVerticalGrid
                }

                wide { SectionTitle("Folders", "New folder") { creatingFolder = true } }
                wide { FolderCards(folders.orEmpty().filter { it.parentId == null }, onFolder) }

                if (recent.isNotEmpty()) {
                    wide { SectionTitle("Recently saved", if (state.files.size > RECENT_COUNT || state.hasMore) "See all" else null, onAllFiles) }
                    fileItems(recent, asGrid = true, selection) { onFile(it, recent) }
                } else if (state.loaded) {
                    wide {
                        Message(R.drawable.ic_cloud_upload, "Nothing saved yet", detail = "Photos, videos and files are kept exactly as they are, at full quality.", action = "Save files", onAction = onAdd)
                    }
                }
            }
        }
    }
    if (creatingFolder) NewFolderDialog(parentId = null, onDismiss = { creatingFolder = false })
    actions.Host(onDone = selection::clear)
}

private fun LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun AssistantHero(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            Modifier.heightIn(min = 128.dp).padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(52.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { VaultIcon(R.drawable.ic_auto_awesome, null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Your vault, understood", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("Ask in your language. Find photos, files and memories.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f))
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    VaultIcon(R.drawable.ic_search, null, Modifier.size(15.dp), MaterialTheme.colorScheme.primary)
                    Text("Ask VoiceVault", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            VaultIcon(R.drawable.ic_arrow_forward, null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun SectionTitle(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (action != null) TextButton(onAction) { Text(action) }
    }
}

/** Folder cards, two in a row on a phone. */
@Composable
fun FolderCards(folders: List<Folder>, onFolder: (Folder) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val perRow = (maxWidth / 168.dp).toInt().coerceIn(2, 6)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            folders.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { FolderCard(it, { onFolder(it) }, Modifier.weight(1f)) }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun FolderCard(folder: Folder, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            VaultIcon(R.drawable.ic_folder, null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary)
            Column {
                Text(folder.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(files(folder.fileCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The two things people come here to do: save something, or find something by asking for it. */
@Composable
fun ActionRow(onAdd: () -> Unit, onSpoken: (List<String>) -> Unit) {
    var listening by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExtendedFloatingActionButton(
            onClick = onAdd,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            VaultIcon(R.drawable.ic_add, null)
            Spacer(Modifier.size(12.dp))
            Text("Save files")
        }
        MicButton({ listening = true })
    }
    if (listening) VoiceSheet(SPEAK_PROMPT, onHeard = { listening = false; onSpoken(it) }, onDismiss = { listening = false })
}

@Composable
private fun TransfersButton(onClick: () -> Unit) {
    val items by vaultApp().transfers.items.collectAsStateWithLifecycle()
    val open = items.count { it.isOpen }
    val failed = items.any { it.status == Transfer.Status.FAILED }
    IconButton(onClick) {
        BadgedBox(badge = {
            if (open > 0) Badge(containerColor = MaterialTheme.colorScheme.primary) { Text("$open") }
            else if (failed) Badge()
        }) {
            VaultIcon(R.drawable.ic_swap_vert, if (open > 0) "Transfers, $open in progress" else if (failed) "Transfers, some failed" else "Transfers")
        }
    }
}

/** Replaces the top bar while files are being selected. */
@Composable
fun SelectionBar(selection: Selection, files: List<VaultFile>, actions: FileActions) {
    val chosen = selection.of(files)
    TopAppBar(
        title = { Text("${selection.count}") },
        navigationIcon = { IconAction(R.drawable.ic_close, "Stop selecting", onClick = selection::clear) },
        actions = {
            IconAction(R.drawable.ic_check, "Select all") { selection.selectAll(files) }
            IconAction(R.drawable.ic_share, "Share") { actions.share(chosen) }
            IconAction(R.drawable.ic_download, "Save to phone") { actions.download(chosen) }
            IconAction(R.drawable.ic_drive_file_move, "Move to another folder") { actions.move(chosen) }
            IconAction(R.drawable.ic_delete, "Delete") { actions.delete(chosen) }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    )
}
