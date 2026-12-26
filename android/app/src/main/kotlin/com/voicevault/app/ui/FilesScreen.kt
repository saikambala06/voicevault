package com.voicevault.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicevault.app.R
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.FileKind
import com.voicevault.app.data.Folder
import com.voicevault.app.data.SortOrder
import com.voicevault.app.data.VaultFile
import com.voicevault.app.data.pathOf
import kotlinx.coroutines.launch

/** One folder, or every file in the vault when [folderId] is null. */
@Composable
fun FilesScreen(
    folderId: String?,
    onBack: () -> Unit,
    onFolder: (Folder) -> Unit,
    onFile: (VaultFile, List<VaultFile>) -> Unit,
    onSpoken: (List<String>) -> Unit,
    onAdd: () -> Unit,
) {
    val app = vaultApp()
    val folders = app.vault.folders.collectAsStateWithLifecycle().value.orEmpty()
    val folder = folders.find { it.id == folderId }
    var kind by rememberSaveable { mutableStateOf<FileKind?>(null) }
    val model = viewModel(key = "files-$kind") { FilesModel(app, folderId, kind) }
    val state by model.state.collectAsStateWithLifecycle()
    val asGrid by app.preferences.gridView.flow.collectAsStateWithLifecycle()
    val selection = rememberSelection()
    val actions = rememberFileActions()
    val grid = rememberLazyGridState()
    BackHandler(selection.isActive) { selection.clear() }

    val nearEnd by remember { derivedStateOf { grid.layoutInfo.run { (visibleItemsInfo.lastOrNull()?.index ?: 0) >= totalItemsCount - 24 } } }
    LaunchedEffect(nearEnd, state.files.size) { if (nearEnd) model.loadMore() }

    Scaffold(
        topBar = {
            if (selection.isActive) SelectionBar(selection, state.files, actions)
            else TopAppBar(
                title = { Text(if (folderId == null) "All files" else folder?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
                actions = {
                    IconAction(if (asGrid) R.drawable.ic_view_list else R.drawable.ic_grid_view, if (asGrid) "Show as list" else "Show as grid") {
                        app.preferences.gridView.value = !asGrid
                    }
                    SortMenu()
                    if (folder != null) FolderMenu(folder, onDeleted = onBack)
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
                state = grid,
                contentPadding = PaddingValues(start = GridMargin, end = GridMargin, bottom = padding.calculateBottomPadding() + 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val wide = { content: @Composable () -> Unit -> item(span = { GridItemSpan(maxLineSpan) }) { content() } }
                val path = folders.pathOf(folder?.parentId)
                if (path.isNotEmpty()) wide { Breadcrumbs(path, onFolder) }
                val inside = folders.filter { folderId != null && it.parentId == folderId }
                if (inside.isNotEmpty()) wide { FolderCards(inside, onFolder) }
                if (folderId == null) wide { KindFilter(kind) { kind = it } }

                val problem = state.problem
                when {
                    state.files.isNotEmpty() -> fileItems(state.files, asGrid, selection) { onFile(it, state.files) }
                    problem != null -> wide { Message(R.drawable.ic_error, "Can't load these files", detail = problem, action = "Try again", onAction = model::refresh) }
                    !state.loaded -> wide { Loading() }
                    kind != null -> wide { Message(kind!!.icon, "No ${kind!!.title.lowercase()} yet") }
                    inside.isEmpty() -> wide { Message(R.drawable.ic_folder_open, "This folder is empty", action = "Save files here", onAction = onAdd) }
                }
                if (state.hasMore) wide { Loading() }
            }
        }
    }
    actions.Host(onDone = selection::clear)
}

@Composable
private fun Breadcrumbs(path: List<Folder>, onFolder: (Folder) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        path.forEach { parent ->
            Text(
                parent.name,
                Modifier.clickable { onFolder(parent) }.padding(vertical = 12.dp, horizontal = 4.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            )
            VaultIcon(R.drawable.ic_chevron_right, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun KindFilter(selected: FileKind?, onSelect: (FileKind?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        FilterChip(selected == null, { onSelect(null) }, { Text("Everything") })
        FileKind.entries.forEach { kind -> FilterChip(selected == kind, { onSelect(kind) }, { Text(kind.title) }) }
    }
}

@Composable
private fun SortMenu() {
    val sort = vaultApp().preferences.sortOrder
    val current by sort.flow.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_sort, "Sort") { open = true }
        DropdownMenu(open, { open = false }) {
            SortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(when (order) { SortOrder.NEWEST -> "Newest first"; SortOrder.OLDEST -> "Oldest first"; SortOrder.NAME -> "Name"; SortOrder.LARGEST -> "Largest first" }) },
                    onClick = { sort.value = order; open = false },
                    trailingIcon = if (order == current) ({ VaultIcon(R.drawable.ic_check, "Selected") }) else null,
                )
            }
        }
    }
}

@Composable
private fun FolderMenu(folder: Folder, onDeleted: () -> Unit) {
    val app = vaultApp()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    Box {
        IconAction(R.drawable.ic_more_vert, "Folder options") { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("New folder inside") }, { open = false; dialog = "new" }, leadingIcon = { VaultIcon(R.drawable.ic_create_new_folder, null) })
            DropdownMenuItem({ Text("Rename folder") }, { open = false; dialog = "rename" }, leadingIcon = { VaultIcon(R.drawable.ic_edit, null) })
            DropdownMenuItem({ Text("Delete folder") }, { open = false; dialog = "delete" }, leadingIcon = { VaultIcon(R.drawable.ic_delete, null) })
        }
    }
    val close = { dialog = null }
    when (dialog) {
        "new" -> NewFolderDialog(parentId = folder.id, onDismiss = close)
        "rename" -> TextDialog("Rename folder", "Folder name", "Rename", initial = folder.name, onDismiss = close, onSubmit = { name ->
            try {
                app.api.renameFolder(folder.id, name)
                app.vault.changed()
                null
            } catch (e: ApiException) {
                e.message
            }
        })
        "delete" -> ConfirmDialog(
            title = "Delete ${folder.name}?",
            detail = "The folder, every folder inside it and all of their files will be removed for good.",
            action = "Delete",
            onDismiss = close,
            onConfirm = {
                scope.launch {
                    try {
                        app.api.deleteFolder(folder.id)
                        onDeleted()
                        app.vault.changed()
                    } catch (e: ApiException) {
                        app.say(e.message.orEmpty())
                    }
                }
            },
        )
    }
}
