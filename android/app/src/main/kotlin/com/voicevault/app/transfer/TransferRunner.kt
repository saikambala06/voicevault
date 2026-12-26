package com.voicevault.app.transfer

import android.net.Uri
import androidx.core.net.toUri
import com.voicevault.app.data.Api
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.NewUpload
import com.voicevault.app.data.PIECE_SIZE
import com.voicevault.app.data.UploadStart
import com.voicevault.app.data.Vault
import com.voicevault.app.data.VaultFile
import com.voicevault.app.data.pathOf
import com.voicevault.app.data.toHex
import com.voicevault.app.transfer.Transfer.Status
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/** Moves files between the phone and the vault, checking that every byte survives the trip. */
class TransferRunner(
    private val api: Api,
    private val vault: Vault,
    private val store: TransferStore,
    private val phoneFiles: PhoneFiles,
    private val phoneStorage: PhoneStorage,
    private val retryDelaysMs: List<Long> = listOf(1_000, 3_000, 8_000),
) {
    private enum class Next { CONTINUE, TRY_LATER, STOP }

    private val running = ConcurrentHashMap<String, Job>()

    @Volatile
    private var active = false

    /** False when nobody is working through the queue and it has to be started. */
    fun isActive(): Boolean = synchronized(this) { active }

    /**
     * Works through the queue, two files at a time, including files added along the way.
     * Returns false when the connection failed and it should be started again later.
     */
    suspend fun run(): Boolean {
        synchronized(this) {
            if (active) return true
            active = true
        }
        val outcome = AtomicReference(Next.CONTINUE)
        try {
            coroutineScope {
                val slots = Semaphore(FILES_AT_ONCE)
                while (outcome.get() == Next.CONTINUE) {
                    slots.acquire()
                    val item = if (outcome.get() == Next.CONTINUE) store.claimNext() else null
                    if (item == null) {
                        slots.release()
                        store.items.first { items -> items.any { it.status == Status.WAITING } || items.none { it.status == Status.RUNNING } }
                        if (finishIfEmpty()) break
                        continue
                    }
                    launch {
                        val next = move(item)
                        if (next != Next.CONTINUE) outcome.set(next)
                        slots.release()
                    }
                }
            }
        } finally {
            synchronized(this) { active = false }
        }
        return outcome.get() != Next.TRY_LATER
    }

    /** Checked together with [isActive], so a file added at the last moment is never left behind. */
    private fun finishIfEmpty() = synchronized(this) {
        val empty = store.items.value.none { it.status == Status.WAITING }
        if (empty) active = false
        empty
    }

    /** Stops one transfer and removes what was already sent. */
    suspend fun cancel(id: String) {
        val item = store.find(id) ?: return
        store.remove { it.id == id }
        running.remove(id)?.cancel()
        item.source?.let { phoneFiles.release(it.toUri(), item.deleteSource) }
        item.uploadId?.let { runCatching { api.cancelUpload(it) } } // The server also clears abandoned uploads itself.
    }

    private suspend fun move(item: Transfer): Next {
        try {
            coroutineScope {
                val job = async { if (item.isUpload) upload(item) else download(item) }
                running[item.id] = job
                job.await()
            }
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                store.edit(item.id) { copy(status = Status.WAITING) } // The system paused us. Continue next time.
                throw e
            }
            // Otherwise the user cancelled this one file; carry on with the next.
        } catch (e: ApiException) {
            if (e.isTemporary || e.code == "signed_out") {
                store.edit(item.id) { copy(status = Status.WAITING, message = e.message) }
                return if (e.isTemporary) Next.TRY_LATER else Next.STOP
            }
            fail(item, e.message)
        } catch (_: SecurityException) {
            fail(item, if (item.isUpload) "VoiceVault can no longer read this file. Add it again." else "The phone didn't allow the file to be saved.")
        } catch (_: FileNotFoundException) {
            fail(item, if (item.isUpload) "This file was moved or deleted from the phone." else "The phone didn't allow the file to be saved.")
        } catch (e: IOException) {
            fail(item, when {
                "ENOSPC" in e.message.orEmpty() -> "The phone's storage is full."
                item.isUpload -> "This file could not be read."
                else -> "This file could not be saved to the phone."
            })
        } finally {
            running.remove(item.id)
        }
        return Next.CONTINUE
    }

    private fun fail(item: Transfer, message: String?) = store.edit(item.id) { copy(status = Status.FAILED, message = message) }

    private suspend fun upload(item: Transfer) {
        val source = item.source!!.toUri()
        val mime = item.mime ?: "application/octet-stream"
        store.edit(item.id) { copy(preparing = true) }
        val facts = phoneFiles.examine(source, mime) { store.progress(item.id, it) }
        store.progress(item.id, 0)
        store.edit(item.id) { copy(size = facts.size, preparing = false) }

        val request = NewUpload(
            name = item.name,
            mime = mime,
            size = facts.size,
            sha256 = facts.sha256,
            folderId = item.folderId,
            note = item.note,
            takenAt = facts.takenAt?.toString(),
            width = facts.width,
            height = facts.height,
            durationMs = facts.durationMs,
            thumb = facts.thumb,
        )

        val start = retrying { api.startUpload(request) }
        val alreadySaved = start.status == "already_saved"
        if (!alreadySaved) {
            store.edit(item.id) { copy(uploadId = start.id) }
            sendPieces(item.id, source, facts, start)
            retrying { api.completeUpload(start.id) }
        }

        store.edit(item.id) {
            copy(status = Status.DONE, uploadId = null, message = if (alreadySaved) "Already in this folder" else null)
        }
        phoneFiles.release(source, item.deleteSource)
        vault.changed()
    }

    private suspend fun sendPieces(id: String, source: Uri, facts: PhoneFiles.Facts, start: UploadStart) = coroutineScope {
        val alreadyThere = start.received.toSet()
        val pieces = ((facts.size + start.chunkSize - 1) / start.chunkSize).toInt()
        val sent = AtomicLongArray(maxOf(pieces, 1)) // Bytes sent of each piece, so the total is right even after a retry.
        fun report(piece: Int, bytes: Int) {
            sent.set(piece, bytes.toLong())
            store.progress(id, (0 until sent.length()).sumOf { sent.get(it) })
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val room = Semaphore(PIECES_AT_ONCE) // Also limits how many 4 MB pieces sit in memory.
        withContext(Dispatchers.IO) {
            phoneFiles.open(source).use { input ->
                for (number in 0 until pieces) {
                    room.acquire()
                    val piece = input.readPiece(start.chunkSize)
                    digest.update(piece)
                    if (number in alreadyThere) {
                        report(number, piece.size)
                        room.release()
                        continue
                    }
                    this@coroutineScope.launch(Dispatchers.IO) {
                        try {
                            retrying { api.sendPiece(start.id, number, piece) { report(number, it) } }
                        } finally {
                            room.release()
                        }
                    }
                }
            }
        }
        // Reading twice must give the same bytes, or the vault would hold a mix of two versions.
        if (digest.digest().toHex() != facts.sha256) {
            runCatching { api.cancelUpload(start.id) }
            throw ApiException("The file changed while it was being saved. Try again.", 409)
        }
    }

    private suspend fun download(item: Transfer) = withContext(Dispatchers.IO) {
        val file: VaultFile = item.file!!
        val folder = vault.folders.value.orEmpty().pathOf(file.folderId).map { it.name }
        val target = phoneStorage.create(file, folder)
        var finished = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            target.output.use { out ->
                var at = 0L
                while (at < file.size) {
                    val end = minOf(at + PIECE_SIZE, file.size) - 1
                    val piece = retrying { api.readPiece(file.id, at, end) { store.progress(item.id, at + it) } }
                    out.write(piece)
                    digest.update(piece)
                    at = end + 1
                }
            }
            if (digest.digest().toHex() != file.sha256) throw ApiException("The copy didn't match the original. Try again.", 422)
            val savedTo = target.publish()
            finished = true
            store.edit(item.id) { copy(status = Status.DONE, savedTo = savedTo.toString()) }
        } finally {
            if (!finished) withContext(NonCancellable) { target.discard() }
        }
    }

    /** Short waits cover a dropped signal. Longer outages are left to the system, which waits for a connection. */
    private suspend fun <T> retrying(action: suspend () -> T): T {
        for (wait in retryDelaysMs) {
            try {
                return action()
            } catch (e: ApiException) {
                if (!e.isTemporary && e.code != "chunk_damaged") throw e
                delay(wait)
            }
        }
        return action()
    }

    private companion object {
        const val FILES_AT_ONCE = 2
        const val PIECES_AT_ONCE = 4
    }
}

/** Reads exactly [size] bytes, or whatever is left at the end of the file. */
private fun InputStream.readPiece(size: Int): ByteArray {
    val piece = ByteArray(size)
    var filled = 0
    while (filled < size) {
        val count = read(piece, filled, size - filled)
        if (count == -1) break
        filled += count
    }
    return if (filled == size) piece else piece.copyOf(filled)
}
