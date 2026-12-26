package com.voicevault.app.transfer

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.exifinterface.media.ExifInterface
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import coil3.video.videoFramePercent
import com.voicevault.app.data.toHex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Reads files from the phone without changing them, and works out what the vault should know about them. */
class PhoneFiles(private val context: Context) {
    /** [lasting] is true when the app can read the file at any time, without a one-off permission from another app. */
    data class Description(val uri: Uri, val name: String, val size: Long, val mime: String, val lasting: Boolean = false)

    class Facts(
        val size: Long,
        val sha256: String,
        val thumb: String?,
        val takenAt: Instant?,
        val width: Int?,
        val height: Int?,
        val durationMs: Long?,
    )

    private val resolver: ContentResolver = context.contentResolver

    /** Name, size and type, quickly, for the screen where the user picks a folder. */
    suspend fun describe(uri: Uri): Description = withContext(Dispatchers.IO) {
        var name: String? = null
        var size = -1L
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            size = uri.toFile().length()
        } else {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
                    if (row.moveToFirst()) {
                        name = row.getString(0)
                        if (!row.isNull(1)) size = row.getLong(1)
                    }
                }
            }
        }
        val base = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"
        val extension = base.substringAfterLast('.', "").lowercase()
        val types = MimeTypeMap.getSingleton()
        val mime = resolver.getType(uri)?.takeIf { it != UNKNOWN_TYPE && '*' !in it }
            ?: types.getMimeTypeFromExtension(extension)
            ?: UNKNOWN_TYPE
        val missing = if (extension.isEmpty()) types.getExtensionFromMimeType(mime) else null
        Description(uri, if (missing == null) base else "$base.$missing", size, mime)
    }

    /**
     * Opens the file exactly as it is stored. Left to itself, Android blanks out where a photo was taken
     * and may convert newer video formats, so the original has to be asked for.
     */
    fun open(uri: Uri): InputStream {
        if (Build.VERSION.SDK_INT >= 29 && canReadLocation()) runCatching {
            val media = if (uri.authority == MediaStore.AUTHORITY) uri else MediaStore.getMediaUri(context, uri)
            return openAsStored(MediaStore.setRequireOriginal(media!!))
        }
        return openAsStored(uri)
    }

    private fun openAsStored(uri: Uri): InputStream {
        if (Build.VERSION.SDK_INT >= 31 && uri.authority == MediaStore.AUTHORITY) runCatching {
            val noConversion = bundleOf(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT to true)
            return resolver.openTypedAssetFileDescriptor(uri, "*/*", noConversion)!!.createInputStream()
        }
        return resolver.openInputStream(uri) ?: throw FileNotFoundException()
    }

    /** Whether Android lets the app see where photos and videos were taken. */
    fun canReadLocation() = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Makes sure the file can still be read later, even if the app is closed before the upload finishes.
     * The system file picker can give lasting access. Files shared by other apps cannot, so those are copied.
     * Returns the address to upload from and whether it is our own copy.
     */
    suspend fun keepAccess(file: Description): Pair<Uri, Boolean> = withContext(Dispatchers.IO) {
        if (file.uri.scheme == ContentResolver.SCHEME_FILE) return@withContext file.uri to true
        if (file.lasting) return@withContext file.uri to false
        try {
            resolver.takePersistableUriPermission(file.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            file.uri to false
        } catch (_: SecurityException) {
            val copy = File(newInboxFolder(), "original")
            try {
                open(file.uri).use { input -> copy.outputStream().use { input.copyTo(it, BUFFER) } }
            } catch (e: Exception) {
                copy.parentFile?.deleteRecursively()
                throw e
            }
            copy.toUri() to true
        }
    }

    /** A private place for camera shots and shared files that are waiting to upload. */
    fun newInboxFolder() = File(File(context.filesDir, INBOX), UUID.randomUUID().toString()).apply { mkdirs() }

    /** Lets go of a source once it has been uploaded or cancelled. */
    fun release(source: Uri, isOurCopy: Boolean) {
        if (isOurCopy) source.toFile().parentFile?.takeIf { it.parentFile?.name == INBOX }?.deleteRecursively()
        else runCatching { resolver.releasePersistableUriPermission(source, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Fingerprints every byte, then reads the date and dimensions and makes a small preview. */
    suspend fun examine(uri: Uri, mime: String, onProgress: (Long) -> Unit = {}): Facts = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        var reported = 0L
        open(uri).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
                size += count
                if (size - reported >= 1024 * 1024) {
                    reported = size
                    onProgress(size)
                }
                ensureActive()
            }
        }
        onProgress(size)

        val isImage = mime.startsWith("image/")
        val isVideo = mime.startsWith("video/")
        var takenAt: Instant? = null
        var width: Int? = null
        var height: Int? = null
        var durationMs: Long? = null
        var cover: Bitmap? = null

        // Previews and dates are extras. A file that cannot be understood is still saved in full.
        if (isImage) runCatching {
            open(uri).use { takenAt = ExifInterface(it).takenAt() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            width = bounds.outWidth.takeIf { it > 0 }
            height = bounds.outHeight.takeIf { it > 0 }
        }
        if (isVideo || mime.startsWith("audio/")) runCatching {
            val media = MediaMetadataRetriever()
            try {
                media.setDataSource(context, uri)
                durationMs = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                if (isVideo) {
                    width = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                    height = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                    takenAt = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(::videoDate)
                } else {
                    cover = media.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }
            } finally {
                media.release()
            }
        }
        if (takenAt == null && (isImage || isVideo)) takenAt = lastModified(uri)

        val preview = runCatching {
            when {
                isImage || isVideo -> smallPicture(uri)
                mime == "application/pdf" -> firstPage(uri)
                else -> cover
            }?.let(::encodePreview)
        }.getOrNull()

        Facts(size, digest.digest().toHex(), preview, takenAt, width, height, durationMs)
    }

    private suspend fun smallPicture(uri: Uri): Bitmap? {
        val request = ImageRequest.Builder(context)
            .data(uri)
            .size(PREVIEW_SIZE)
            .videoFramePercent(0.1) // The very first frame of a video is often black.
            .allowHardware(false)
            .build()
        return SingletonImageLoader.get(context).execute(request).image?.toBitmap()
    }

    private fun firstPage(uri: Uri): Bitmap? = resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
        PdfRenderer(descriptor).use { pdf ->
            pdf.openPage(0).use { page ->
                val height = (PREVIEW_SIZE * page.height / page.width.coerceAtLeast(1)).coerceIn(1, PREVIEW_SIZE * 2)
                createBitmap(PREVIEW_SIZE, height).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    private fun encodePreview(source: Bitmap): String {
        val shrink = PREVIEW_SIZE.toFloat() / minOf(source.width, source.height)
        val sized = if (shrink >= 1) source
        else source.scale((source.width * shrink).toInt().coerceAtLeast(1), (source.height * shrink).toInt().coerceAtLeast(1))
        // JPEG has no transparency, so logos and stickers go on white instead of turning black.
        val flat = createBitmap(sized.width, sized.height)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(sized, 0f, 0f, null) }
        val out = ByteArrayOutputStream()
        flat.compress(Bitmap.CompressFormat.JPEG, 78, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun lastModified(uri: Uri): Instant? = runCatching {
        val millis = if (uri.scheme == ContentResolver.SCHEME_FILE) uri.toFile().lastModified()
        else resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
            ?.use { row -> if (row.moveToFirst() && !row.isNull(0)) row.getLong(0) else 0L } ?: 0L
        Instant.ofEpochMilli(millis).takeIf { millis > 0 }
    }.getOrNull()

    private companion object {
        const val PREVIEW_SIZE = 480
        const val BUFFER = 256 * 1024
        const val INBOX = "inbox"
        const val UNKNOWN_TYPE = "application/octet-stream"
    }
}

/** When the photo was taken. Cameras that do not record a time zone are read in the phone's own. */
internal fun ExifInterface.takenAt(): Instant? {
    val text = getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: getAttribute(ExifInterface.TAG_DATETIME) ?: return null
    val local = runCatching { LocalDateTime.parse(text.trim(), DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")) }.getOrNull() ?: return null
    val offset = getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)?.let { runCatching { ZoneOffset.of(it.trim()) }.getOrNull() }
    return local.atZone(offset ?: ZoneId.systemDefault()).toInstant()
}

/** Videos store UTC as "20261222T083000.000Z". Cameras without a clock write 1904, which is ignored. */
internal fun videoDate(text: String): Instant? = runCatching {
    LocalDateTime.parse(text.take(15), DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")).toInstant(ZoneOffset.UTC)
}.getOrNull()?.takeIf { it.epochSecond > 0 }
