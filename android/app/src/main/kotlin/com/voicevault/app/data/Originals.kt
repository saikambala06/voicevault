package com.voicevault.app.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The size of the pieces files travel in. Must match CHUNK_SIZE on the server. */
const val PIECE_SIZE = 4L * 1024 * 1024

/** Copies of originals kept on the phone while they are viewed, shared or opened in another app. */
class Originals(private val context: Context, private val api: Api) {
    private val dir = File(context.cacheDir, "originals")
    private val lock = Mutex()

    fun cached(file: VaultFile): File? = place(file).takeIf { it.exists() && it.length() == file.size }

    /**
     * Returns the full original, downloading it first if needed.
     * Older copies are removed to make room, except those in [keep].
     */
    suspend fun get(file: VaultFile, keep: Set<String> = emptySet(), onProgress: (Long) -> Unit = {}): File = withContext(Dispatchers.IO) {
        cached(file)?.let {
            it.setLastModified(System.currentTimeMillis())
            return@withContext it
        }
        lock.withLock {
            cached(file)?.let { return@withLock it }
            val target = place(file)
            target.parentFile!!.mkdirs()
            makeRoom(file.size, keep)

            val partial = File(target.parentFile, "partial")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                partial.outputStream().use { out ->
                    var at = 0L
                    while (at < file.size) {
                        val end = minOf(at + PIECE_SIZE, file.size) - 1
                        val piece = api.readPiece(file.id, at, end) { onProgress(at + it) }
                        out.write(piece)
                        digest.update(piece)
                        at = end + 1
                    }
                }
                if (digest.digest().toHex() != file.sha256) throw ApiException("The copy didn't match the original. Try again.", 422)
                check(partial.renameTo(target))
            } finally {
                partial.delete()
            }
            target
        }
    }

    /** An address other apps can read, for sharing and "open with". */
    fun shareableUri(copy: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)

    fun sizeOnPhone(): Long = dir.walk().filter { it.isFile }.sumOf { it.length() }

    fun clear() {
        dir.deleteRecursively()
    }

    // Each copy sits in a folder named after its id, so it can keep its real name when it is shared.
    private fun place(file: VaultFile) = File(File(dir, file.id), file.name.takeLast(120))

    private fun makeRoom(needed: Long, keep: Set<String>) {
        val copies = dir.walk().filter { it.isFile && it.parentFile?.name !in keep }.sortedBy { it.lastModified() }.toMutableList()
        var used = copies.sumOf { it.length() }
        while (copies.isNotEmpty() && used + needed > KEEP_BYTES) {
            val oldest = copies.removeAt(0)
            used -= oldest.length()
            oldest.parentFile?.deleteRecursively()
        }
    }

    private companion object {
        const val KEEP_BYTES = 400L * 1024 * 1024
    }
}
