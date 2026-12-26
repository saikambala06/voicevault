package com.voicevault.app.transfer

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import com.voicevault.app.data.FileKind
import com.voicevault.app.data.VaultFile
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream

/**
 * Saves originals to the phone's shared storage, in the same folders as in the vault.
 * Photos and videos go where the gallery looks: Pictures/VoiceVault/Family, Movies/VoiceVault/Family.
 */
class PhoneStorage(private val context: Context) {
    interface Target {
        val output: OutputStream

        /** Makes the finished file visible to other apps and returns its address. */
        fun publish(): Uri
        fun discard()
    }

    fun create(file: VaultFile, folder: List<String>): Target {
        val path = (listOf("VoiceVault") + folder).joinToString("/")
        if (Build.VERSION.SDK_INT < 29) return SharedFile(file, path)
        return runCatching { MediaEntry(file, collectionFor(file.kind), "${directoryFor(file.kind)}/$path") }
            // The media store refuses types it does not know, such as some RAW photos. Downloads takes anything.
            .getOrElse { MediaEntry(file, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_DOWNLOADS}/$path") }
    }

    private fun directoryFor(kind: FileKind) = when (kind) {
        FileKind.IMAGE -> Environment.DIRECTORY_PICTURES
        FileKind.VIDEO -> Environment.DIRECTORY_MOVIES
        FileKind.AUDIO -> Environment.DIRECTORY_MUSIC
        else -> Environment.DIRECTORY_DOWNLOADS
    }

    @RequiresApi(29)
    private fun collectionFor(kind: FileKind) = when (kind) {
        FileKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        FileKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        FileKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }

    @RequiresApi(29)
    private inner class MediaEntry(file: VaultFile, collection: Uri, path: String) : Target {
        private val resolver = context.contentResolver
        private val uri = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, file.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw FileNotFoundException(file.name)

        override val output = resolver.openOutputStream(uri) ?: throw FileNotFoundException(file.name)

        override fun publish(): Uri {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        }

        override fun discard() {
            resolver.delete(uri, null, null)
        }
    }

    /** Android 8 and 9 write to shared storage directly. */
    private inner class SharedFile(private val file: VaultFile, path: String) : Target {
        private val target: File = run {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(directoryFor(file.kind)), path).apply { mkdirs() }
            val stem = file.name.substringBeforeLast('.')
            val extension = file.name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            generateSequence(0) { it + 1 }.map { File(folder, if (it == 0) file.name else "$stem ($it)$extension") }.first { !it.exists() }
        }

        override val output: OutputStream = target.outputStream()

        override fun publish(): Uri {
            MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(file.mime), null)
            return FileProvider.getUriForFile(context, "${context.packageName}.files", target)
        }

        override fun discard() {
            target.delete()
        }
    }
}
