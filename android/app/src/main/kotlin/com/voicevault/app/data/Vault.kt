package com.voicevault.app.data

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The folder list every screen shares, and a signal that tells open screens to reload their files. */
class Vault(private val api: Api) {
    private val _folders = MutableStateFlow<List<Folder>?>(null)

    /** Null until the first load. */
    val folders: StateFlow<List<Folder>?> = _folders.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /** Goes up whenever files or folders change. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val _problem = MutableStateFlow<String?>(null)

    /** Why the folders could not be loaded, ready to show. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    suspend fun refreshFolders() {
        try {
            _folders.value = api.folders()
            _problem.value = null
        } catch (e: ApiException) {
            _problem.value = e.message
        }
    }

    /** Reloads the folders whenever something changes, but not more than once a second during a big upload. */
    @OptIn(FlowPreview::class)
    suspend fun keepFresh(): Unit = revision.debounce(180).collect { refreshFolders() }

    fun changed() = _revision.update { it + 1 }

    fun clear() {
        _folders.value = null
        _problem.value = null
    }

    fun folder(id: String?) = _folders.value?.find { it.id == id }

    suspend fun createFolder(name: String, parentId: String?): Folder {
        val folder = api.createFolder(name, parentId)
        _folders.update { (it.orEmpty() + folder).sortedBy { each -> each.name.lowercase() } }
        return folder
    }
}

/** From the top folder down to this one, for example Trips then Goa. */
fun List<Folder>.pathOf(id: String?): List<Folder> {
    val byId = associateBy { it.id }
    return generateSequence(byId[id]) { byId[it.parentId] }.take(20).toList().asReversed()
}

/** Every folder in reading order, each directly under its parent, with its depth. */
fun List<Folder>.asTree(): List<Pair<Folder, Int>> {
    val children = groupBy { it.parentId }
    fun walk(parent: String?, depth: Int): List<Pair<Folder, Int>> =
        children[parent].orEmpty().flatMap { listOf(it to depth) + walk(it.id, depth + 1) }
    return walk(null, 0)
}
