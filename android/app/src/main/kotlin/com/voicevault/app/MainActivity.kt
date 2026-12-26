package com.voicevault.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.Folder
import com.voicevault.app.data.VaultFile
import com.voicevault.app.data.cleanServerAddress
import com.voicevault.app.ui.AddSheet
import com.voicevault.app.ui.AssistantScreen
import com.voicevault.app.ui.ConnectScreen
import com.voicevault.app.ui.FilesScreen
import com.voicevault.app.ui.GalleryScreen
import com.voicevault.app.ui.HomeScreen
import com.voicevault.app.ui.SaveScreen
import com.voicevault.app.ui.SearchScreen
import com.voicevault.app.ui.SettingsScreen
import com.voicevault.app.ui.SignInScreen
import com.voicevault.app.ui.TransfersScreen
import com.voicevault.app.ui.VaultTheme
import com.voicevault.app.ui.ViewerScreen
import com.voicevault.app.voice.WakeWordListener
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

class MainActivity : ComponentActivity() {
    private val app get() = application as VaultApp

    /** Set when the notification was tapped. */
    private val showTransfers = MutableStateFlow(false)

    /** A server address from a voicevault://connect link, waiting for the user's yes. */
    private val offeredServer = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        if (app.session.current.server == null) cleanServerAddress(BuildConfig.DEFAULT_SERVER)?.let(app.session::connect)

        setContent {
            VaultTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    val session by app.session.state.collectAsStateWithLifecycle()
                    val server = session.server
                    when {
                        server == null -> ConnectScreen()
                        session.token == null -> SignInScreen(server)
                        else -> SignedIn(showTransfers)
                    }
                    ConnectOffer()

                    val snackbar = remember { SnackbarHostState() }
                    LaunchedEffect(Unit) { app.messages.collect { snackbar.showSnackbar(it) } }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.startTransfers()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        when (intent.action) {
            ACTION_SHOW_TRANSFERS -> showTransfers.value = true
            Intent.ACTION_VIEW -> offeredServer.value = intent.data?.getQueryParameter("server")?.let(::cleanServerAddress)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> receiveShared(intent)
        }
    }

    /** Files shared from the gallery, WhatsApp or any other app. */
    private fun receiveShared(intent: Intent) {
        val many = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val one = if (many == null) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else null
        // Only accept addresses from other apps, never a path into our own private files.
        val uris = (many ?: listOfNotNull(one)).filter { it.scheme == "content" && it.authority?.startsWith(packageName) == false }.distinct()
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        lifecycleScope.launch {
            app.picked.value = when {
                uris.isNotEmpty() -> uris.map { app.phoneFiles.describe(it) }
                !text.isNullOrBlank() -> listOf(app.phoneFiles.describe(textFile(text)))
                else -> return@launch
            }
        }
    }

    private fun textFile(text: String): Uri {
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))
        return File(app.phoneFiles.newInboxFolder(), "Note $time.txt").apply { writeText(text) }.toUri()
    }

    /** Links can come from any web page, so the address is always shown and never used without asking. */
    @Composable
    private fun ConnectOffer() {
        val server = offeredServer.collectAsStateWithLifecycle().value ?: return
        val session by app.session.state.collectAsStateWithLifecycle()
        val close = { offeredServer.value = null }
        if (server == session.server) {
            LaunchedEffect(server) { close() }
            return
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Connect to this vault?") },
            text = { Text(server.substringAfter("://") + if (session.token != null) "\n\nYou will be signed out of your current vault." else "") },
            confirmButton = {
                TextButton({
                    close()
                    lifecycleScope.launch {
                        try {
                            app.api.health(server)
                            app.signOut(forgetServer = true)
                            app.session.connect(server)
                        } catch (e: ApiException) {
                            app.say(e.message.orEmpty())
                        }
                    }
                }) { Text("Connect") }
            },
            dismissButton = { TextButton(close) { Text("Cancel") } },
        )
    }

    companion object {
        const val ACTION_SHOW_TRANSFERS = "com.voicevault.app.SHOW_TRANSFERS"
    }
}

@Serializable private data object Home
@Serializable private data class Files(val folderId: String? = null)
@Serializable private data class Search(val spoken: List<String> = emptyList())
@Serializable private data class Assistant(val initial: String = "", val autoListen: Boolean = false)
@Serializable private data class View(val fileId: String)
@Serializable private data class GalleryPicker(val folderId: String? = null)
@Serializable private data class Save(val folderId: String? = null)
@Serializable private data object Transfers
@Serializable private data object Settings

@Composable
private fun SignedIn(showTransfers: MutableStateFlow<Boolean>) {
    val app = com.voicevault.app.ui.vaultApp()
    val context = LocalContext.current
    val nav = rememberNavController()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentEntry by nav.currentBackStackEntryAsState()
    val route = currentEntry?.destination?.route
    val wakeEnabled by app.preferences.wakeWord.flow.collectAsStateWithLifecycle()
    val voiceBusy by app.voiceSessionActive.collectAsStateWithLifecycle()
    val wakeWord = remember(context, nav) {
        WakeWordListener(context) { command ->
            nav.navigate(Assistant(initial = command, autoListen = command.isBlank())) { launchSingleTop = true }
        }
    }

    LifecycleResumeEffect(wakeEnabled, voiceBusy, route) {
        val isAssistant = route?.startsWith(Assistant::class.qualifiedName.orEmpty()) == true
        if (wakeEnabled && !voiceBusy && !isAssistant) wakeWord.start()
        onPauseOrDispose { wakeWord.stop() }
    }

    LaunchedEffect(Unit) {
        app.startTransfers()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { app.vault.keepFresh() }
    }
    // Files shared from another app go straight to the save screen, also when signing in came first.
    val picked by app.picked.collectAsStateWithLifecycle()
    LaunchedEffect(picked.isNotEmpty()) { if (picked.isNotEmpty() && !nav.isAt<Save>()) nav.navigate(Save()) }
    LaunchedEffect(Unit) {
        showTransfers.collect { if (it) { showTransfers.value = false; nav.navigate(Transfers) { launchSingleTop = true } } }
    }

    val back: () -> Unit = { nav.popBackStack() }
    val openFolder = { folder: Folder -> nav.navigate(Files(folder.id)) }
    val openFile = { file: VaultFile, all: List<VaultFile> -> app.viewing = all; nav.navigate(View(file.id)) }
    val search = { heard: List<String> -> nav.navigate(Search(heard)) }
    var addingTo by rememberSaveable { mutableStateOf<String?>(null) } // A folder id, or "" for no particular folder.
    val add = { folderId: String? -> addingTo = folderId.orEmpty() }

    NavHost(nav, Home) {
        composable<Home> {
            HomeScreen(
                onFolder = openFolder, onAllFiles = { nav.navigate(Files()) }, onFile = openFile, onType = { nav.navigate(Assistant()) }, onSpoken = search,
                onAdd = { add(null) }, onTransfers = { nav.navigate(Transfers) }, onSettings = { nav.navigate(Settings) },
            )
        }
        composable<Files> { entry ->
            val folderId = entry.toRoute<Files>().folderId
            FilesScreen(folderId, back, openFolder, openFile, onSpoken = search, onAdd = { add(folderId) })
        }
        composable<Search> { SearchScreen(it.toRoute<Search>().spoken, back, openFolder, openFile) }
        composable<Assistant> { entry ->
            val assistant = entry.toRoute<Assistant>()
            AssistantScreen(
                initial = assistant.initial,
                autoListen = assistant.autoListen,
                onBack = back,
                onSearch = { nav.navigate(Search(listOf(it))) },
                onHome = { nav.navigate(Home) { popUpTo<Home>(); launchSingleTop = true } },
                onSettings = { nav.navigate(Settings) },
                onTransfers = { nav.navigate(Transfers) },
                onAddFiles = { add(null) },
                onFolder = openFolder,
            )
        }
        composable<View> { ViewerScreen(it.toRoute<View>().fileId, back) }
        composable<GalleryPicker> { entry ->
            GalleryScreen(back, onPicked = { nav.navigate(Save(entry.toRoute<GalleryPicker>().folderId)) { popUpTo<GalleryPicker> { inclusive = true } } })
        }
        composable<Save> { SaveScreen(it.toRoute<Save>().folderId, back, onSaved = back) }
        composable<Transfers> { TransfersScreen(back) }
        composable<Settings> { SettingsScreen(back) }
    }

    addingTo?.let { id ->
        val folderId = id.ifEmpty { null }
        AddSheet(
            onGallery = { addingTo = null; nav.navigate(GalleryPicker(folderId)) },
            onPicked = { addingTo = null; nav.navigate(Save(folderId)) { launchSingleTop = true } },
            onDismiss = { addingTo = null },
        )
    }
}

private inline fun <reified T : Any> NavHostController.isAt() = currentBackStackEntry?.destination?.route?.startsWith(T::class.qualifiedName.orEmpty()) == true
