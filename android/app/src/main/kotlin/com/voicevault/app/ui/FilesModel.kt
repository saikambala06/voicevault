package com.voicevault.app.ui

import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.voicevault.app.VaultApp
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.FileKind
import com.voicevault.app.data.SortOrder
import com.voicevault.app.data.VaultFile
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A list of files that loads page by page and reloads itself when something in the vault changes. */
@OptIn(FlowPreview::class)
class FilesModel(
    private val app: VaultApp,
    private val folderId: String? = null,
    private val kind: FileKind? = null,
    private val fixedSort: SortOrder? = null,
) : ViewModel() {
    data class State(
        val files: List<VaultFile> = emptyList(),
        val hasMore: Boolean = false,
        val loaded: Boolean = false,
        val refreshing: Boolean = false,
        val problem: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()
    private val loading = Mutex()

    init {
        viewModelScope.launch {
            combine(app.vault.revision, app.preferences.sortOrder.flow) { _, _ -> }
                .debounce(220)
                .collect { reload() }
        }
    }

    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            app.vault.refreshFolders()
            reload()
        }
    }

    fun loadMore() {
        if (!_state.value.hasMore || loading.isLocked) return
        viewModelScope.launch {
            load {
                val page = page(_state.value.files.size)
                _state.update { it.copy(files = (it.files + page.files).distinctBy(VaultFile::id), hasMore = page.hasMore) }
            }
        }
    }

    private suspend fun reload() = load {
        val wanted = _state.value.files.size
        val files = mutableListOf<VaultFile>()
        var more: Boolean
        do {
            val nextPage = page(files.size)
            files += nextPage.files
            more = nextPage.hasMore
        } while (more && files.size < wanted)
        _state.value = State(files.distinctBy(VaultFile::id), more, loaded = true)
    }

    private suspend fun page(skip: Int) = app.api.files(folderId, kind, fixedSort ?: app.preferences.sortOrder.value, skip)

    private suspend fun load(work: suspend () -> Unit) = loading.withLock {
        try {
            work()
        } catch (e: ApiException) {
            _state.update { it.copy(problem = e.message, refreshing = false) }
        }
    }
}

/** The files picked by a long press. Empty means nothing is being selected. */
@Stable
class Selection(initial: List<String> = emptyList()) {
    private val ids = initial.toMutableStateList()
    val isActive get() = ids.isNotEmpty()
    val count get() = ids.size
    operator fun contains(file: VaultFile) = file.id in ids
    fun toggle(file: VaultFile) { if (!ids.remove(file.id)) ids.add(file.id) }
    fun clear() = ids.clear()
    fun selectAll(files: List<VaultFile>) { ids.clear(); ids.addAll(files.map { it.id }) }
    fun of(files: List<VaultFile>) = files.filter { it.id in ids }

    companion object {
        val Saver = listSaver<Selection, String>({ it.ids.toList() }, { Selection(it) })
    }
}

@Composable
fun rememberSelection() = rememberSaveable(saver = Selection.Saver) { Selection() }

/** Adds files to a grid, either as squares or as full-width rows. */
fun LazyGridScope.fileItems(
    files: List<VaultFile>,
    asGrid: Boolean,
    selection: Selection,
    folderName: (VaultFile) -> String? = { null },
    onOpen: (VaultFile) -> Unit,
) {
    val click = { file: VaultFile -> if (selection.isActive) selection.toggle(file) else onOpen(file) }
    items(files, key = { it.id }, span = if (asGrid) null else ({ GridItemSpan(maxLineSpan) }), contentType = { if (asGrid) "tile" else "row" }) { file ->
        if (asGrid) FileTile(file, file in selection, { click(file) }, { selection.toggle(file) })
        else FileRow(file, folderName(file), file in selection, { click(file) }, { selection.toggle(file) }, Modifier.bleed())
    }
}

/** Cancels the grid's side margins, so rows reach the edges of the screen. */
fun Modifier.bleed() = layout { measurable, constraints ->
    val extra = GridMargin.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

val GridMargin = 16.dp
