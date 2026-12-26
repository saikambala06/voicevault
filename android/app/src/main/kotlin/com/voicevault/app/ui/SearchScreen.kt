package com.voicevault.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voicevault.app.R
import com.voicevault.app.VaultApp
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.Folder
import com.voicevault.app.data.SearchResult
import com.voicevault.app.data.VaultFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class SearchModel(private val app: VaultApp, spoken: List<String>) : ViewModel() {
    data class State(val result: SearchResult? = null, val busy: Boolean = false, val problem: String? = null)

    /** What to look for. Several entries are several guesses at the same spoken sentence. */
    private class Request(val heard: List<String>, val typed: Boolean)

    private val request = MutableStateFlow(Request(spoken, typed = false))
    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            var last: Request? = null
            combine(request, app.vault.revision) { request, _ -> request }.collectLatest { now ->
                val isNew = now !== last
                last = now
                if (now.heard.isEmpty()) {
                    _state.value = State()
                    return@collectLatest
                }
                if (isNew && now.typed) delay(350) // Wait for a pause in typing.
                if (isNew) _state.value = _state.value.copy(busy = true, problem = null)
                _state.value = try {
                    State(app.api.search(now.heard))
                } catch (e: ApiException) {
                    State(problem = e.message)
                }
            }
        }
    }

    fun type(text: String) {
        if (listOf(text.trim()) != request.value.heard) request.value = Request(listOf(text.trim()).filter { it.isNotEmpty() }, typed = true)
    }

    fun speak(heard: List<String>) {
        request.value = Request(heard, typed = false)
    }

    fun retry() {
        request.value = Request(request.value.heard, typed = false)
    }
}

@Composable
fun SearchScreen(spoken: List<String>, onBack: () -> Unit, onFolder: (Folder) -> Unit, onFile: (VaultFile, List<VaultFile>) -> Unit) {
    val app = vaultApp()
    val model = viewModel { SearchModel(app, spoken) }
    val state by model.state.collectAsStateWithLifecycle()
    val folders = app.vault.folders.collectAsStateWithLifecycle().value.orEmpty()
    val asGrid by app.preferences.gridView.flow.collectAsStateWithLifecycle()
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(spoken.firstOrNull().orEmpty().let { TextFieldValue(it, TextRange(it.length)) })
    }
    var listening by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    val selection = rememberSelection()
    val actions = rememberFileActions()
    val result = state.result
    BackHandler(selection.isActive) { selection.clear() }
    LaunchedEffect(Unit) { if (text.text.isEmpty()) focus.requestFocus() }

    fun speak(heard: List<String>) {
        listening = false
        keyboard.clearFocus()
        text = TextFieldValue(heard.first(), TextRange(heard.first().length))
        model.speak(heard)
    }

    Scaffold(
        topBar = {
            if (selection.isActive) SelectionBar(selection, result?.files.orEmpty(), actions)
            else TopAppBar(
                title = {
                    TextField(
                        value = text,
                        onValueChange = { text = it; model.type(it.text) },
                        placeholder = { Text("Search files and folders") },
                        singleLine = true,
                        shape = CircleShape,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        trailingIcon = if (text.text.isEmpty()) null else ({
                            IconAction(R.drawable.ic_close, "Clear") { text = TextFieldValue(); model.type(""); focus.requestFocus() }
                        }),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions { keyboard.clearFocus() },
                        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                        modifier = Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus),
                    )
                },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (!selection.isActive) Box(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(bottom = 16.dp), Alignment.Center) { MicButton({ listening = true }) }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(start = GridMargin, end = GridMargin, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val wide = { content: @Composable () -> Unit -> item(span = { GridItemSpan(maxLineSpan) }) { content() } }
            val problem = state.problem
            when {
                problem != null -> wide { Message(R.drawable.ic_error, "Couldn't search", detail = problem, action = "Try again", onAction = model::retry) }
                state.busy && result == null -> wide { Loading() }
                result == null -> wide { Examples { speak(listOf(it)) } }
                else -> {
                    if (result.understood.isNotEmpty()) wide { Understood(result.understood, result.aiAssisted) }
                    val found = folders.filter { it.id in result.folders }
                    if (found.isEmpty() && result.files.isEmpty()) {
                        wide {
                            Message(R.drawable.ic_search, "Nothing found for \"${text.text}\"", detail = "Try fewer words, or a file name, folder, type or date. Descriptions you add to files are searched too.")
                        }
                    }
                    result.note?.let { note -> wide { Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    if (found.isNotEmpty()) wide { FolderCards(found, onFolder) }
                    val names = folders.associate { it.id to it.name }
                    fileItems(result.files, asGrid, selection, folderName = { names[it.folderId] }) { onFile(it, result.files) }
                }
            }
        }
    }
    if (listening) VoiceSheet(SPEAK_PROMPT, onHeard = ::speak, onDismiss = { listening = false })
    actions.Host(onDone = selection::clear)
}

/** Shows how the sentence was read, so a wrong guess is easy to spot. */
@Composable
private fun Understood(parts: List<String>, aiAssisted: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VaultIcon(R.drawable.ic_auto_awesome, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
            Text(if (aiAssisted) "AI understood" else "I understood", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.forEach {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(it, Modifier.padding(horizontal = 14.dp, vertical = 7.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun Examples(onPick: (String) -> Unit) {
    Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            VaultIcon(R.drawable.ic_auto_awesome, null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
            Text("Ask your vault", style = MaterialTheme.typography.titleLarge)
        }
        Text("Use a name, date, folder, file type—or just describe what you remember. Deep search understands meanings, so “god photos” also finds deities, temples and poojas saved in your vault.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Try asking", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        listOf("God photos", "Photos from last week", "Videos in Family", "Wedding videos", "PDF from this month", "నిన్నటి ఫోటోలు", "कल के वीडियो").forEach { example ->
            Surface(
                onClick = { onPick(example) },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    VaultIcon(R.drawable.ic_search, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
                    Text(example, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
