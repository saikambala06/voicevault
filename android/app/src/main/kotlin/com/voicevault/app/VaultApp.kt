package com.voicevault.app

import android.app.Application
import android.net.Uri
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.map.Mapper
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import com.voicevault.app.data.Api
import com.voicevault.app.data.Folder
import com.voicevault.app.data.Gallery
import com.voicevault.app.data.Originals
import com.voicevault.app.data.Preferences
import com.voicevault.app.data.Session
import com.voicevault.app.data.Vault
import com.voicevault.app.data.VaultFile
import com.voicevault.app.transfer.BackgroundTransfers
import com.voicevault.app.transfer.PhoneFiles
import com.voicevault.app.transfer.PhoneStorage
import com.voicevault.app.transfer.Transfer
import com.voicevault.app.transfer.TransferNotification
import com.voicevault.app.transfer.TransferRunner
import com.voicevault.app.transfer.TransferStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Holds the parts of the app that every screen shares. */
class VaultApp : Application(), SingletonImageLoader.Factory {
    /** For work that must outlive the screen that started it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val session by lazy { Session(this) }
    val preferences by lazy { Preferences(this) }
    val api by lazy { Api(session) }
    val vault by lazy { Vault(api) }
    val originals by lazy { Originals(this, api) }
    val gallery by lazy { Gallery(this) }
    val phoneFiles by lazy { PhoneFiles(this) }
    val transfers by lazy { TransferStore(this) }
    val runner by lazy { TransferRunner(api, vault, transfers, phoneFiles, PhoneStorage(this)) }

    /** True while a voice sheet is using Android's speech service; the wake listener pauses. */
    val voiceSessionActive = MutableStateFlow(false)

    /** Files chosen but not yet saved, on their way to the save screen. */
    val picked = MutableStateFlow<List<PhoneFiles.Description>>(emptyList())

    /** The files the viewer can swipe through. */
    var viewing: List<VaultFile> = emptyList()

    private val _messages = Channel<String>(Channel.BUFFERED)

    /** Short notes shown at the bottom of whichever screen is open. */
    val messages = _messages.receiveAsFlow()
    fun say(message: String) {
        _messages.trySend(message)
    }

    override fun onCreate() {
        super.onCreate()
        TransferNotification.createChannel(this)
    }

    /** Queues files for upload. The originals are read as they are, with no conversion. */
    fun save(files: List<PhoneFiles.Description>, folder: Folder, note: String) {
        scope.launch {
            val ready = mutableListOf<Transfer>()
            fun queue() {
                transfers.add(ready.toList())
                ready.clear()
                startTransfers()
            }
            for (file in files) {
                val item = Transfer(name = file.name, size = file.size, mime = file.mime, folderId = folder.id, folderName = folder.name, note = note, source = file.uri.toString())
                try {
                    val (source, isOurCopy) = phoneFiles.keepAccess(file)
                    ready += item.copy(source = source.toString(), deleteSource = isOurCopy)
                    if (isOurCopy) queue() // Copying large files takes a while, so don't wait for the rest.
                } catch (e: Exception) {
                    val why = if ("ENOSPC" in e.message.orEmpty()) "The phone's storage is full." else "This file could not be read. Add it again."
                    ready += item.copy(status = Transfer.Status.FAILED, message = why)
                }
            }
            queue()
        }
    }

    /** Queues originals to be saved in the phone's gallery or Downloads. */
    fun download(files: List<VaultFile>) {
        transfers.add(files.map { Transfer(name = it.name, size = it.size, mime = it.mime, folderId = it.folderId, folderName = vault.folder(it.folderId)?.name.orEmpty(), file = it) })
        startTransfers()
    }

    fun retry(transfer: Transfer) {
        transfers.edit(transfer.id) { copy(status = Transfer.Status.WAITING, message = null) }
        startTransfers()
    }

    /** Starts working through the queue. Files added while it is running are picked up without this. */
    fun startTransfers() {
        val waiting = transfers.items.value.any { it.status == Transfer.Status.WAITING }
        if (waiting && session.current.token != null && !runner.isActive()) BackgroundTransfers.start(this)
    }

    /** Applies a changed Wi-Fi setting to transfers that are already under way. */
    fun restartTransfers() {
        BackgroundTransfers.stop(this)
        scope.launch {
            withTimeoutOrNull(5_000) { while (runner.isActive()) delay(100) }
            startTransfers()
        }
    }

    fun signOut(forgetServer: Boolean = false) {
        BackgroundTransfers.stop(this)
        transfers.items.value.forEach { item -> item.source?.let { phoneFiles.release(Uri.parse(it), item.deleteSource) } }
        transfers.remove { true }
        originals.clear()
        api.http.cache?.evictAll() // Account-specific previews must not survive sign-out on this device.
        SingletonImageLoader.get(this).run { memoryCache?.clear(); diskCache?.clear() }
        vault.clear()
        if (forgetServer) session.forgetServer() else session.signOut()
    }

    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { api.http }))
            add(if (Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
            add(VideoFrameDecoder.Factory())
            add(Gallery.PreviewKeyer())
            if (Build.VERSION.SDK_INT >= 29) add(Gallery.PreviewFetcher.Factory()) else add(Mapper<Gallery.Item, Uri> { item, _ -> item.uri })
        }
        .crossfade(150)
        .build()
}
