package com.voicevault.app.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The photos and videos on the phone.
 * The system's own photo picker removes the location from every photo it hands over,
 * so the app shows the gallery itself and can read the untouched originals.
 */
class Gallery(private val context: Context) {
    enum class Access { NONE, SOME, ALL }

    data class Item(val uri: Uri, val name: String, val size: Long, val mime: String, val addedAt: Long, val album: String, val durationMs: Long?) {
        val isVideo get() = durationMs != null
    }

    fun access(): Access = when {
        Build.VERSION.SDK_INT < 33 -> if (granted(Manifest.permission.READ_EXTERNAL_STORAGE)) Access.ALL else Access.NONE
        granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> Access.ALL
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.SOME
        granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO) -> Access.SOME
        else -> Access.NONE
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Everything the app may see, newest first. */
    suspend fun items(): List<Item> = withContext(Dispatchers.IO) {
        (query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, isVideo = false) + query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isVideo = true))
            .sortedByDescending { it.addedAt }
    }

    private fun query(collection: Uri, isVideo: Boolean): List<Item> {
        val columns = listOfNotNull(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME, // Videos use the same column name.
            if (isVideo) MediaStore.Video.VideoColumns.DURATION else null,
        )
        return context.contentResolver.query(collection, columns.toTypedArray(), null, null, null)?.use { row ->
            buildList {
                while (row.moveToNext()) {
                    add(
                        Item(
                            uri = ContentUris.withAppendedId(collection, row.getLong(0)),
                            name = row.getString(1) ?: "File",
                            size = row.getLong(2),
                            mime = row.getString(3) ?: if (isVideo) "video/mp4" else "image/jpeg",
                            addedAt = row.getLong(4),
                            album = row.getString(5) ?: "Phone",
                            durationMs = if (isVideo) row.getLong(6) else null,
                        ),
                    )
                }
            }
        }.orEmpty()
    }

    companion object {
        fun permissions(): Array<String> = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION,
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION)
            Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    /** Uses the small previews Android already has, which is far quicker than opening every original. */
    @RequiresApi(29)
    class PreviewFetcher(private val item: Item, private val options: Options) : Fetcher {
        override suspend fun fetch(): FetchResult {
            val bitmap = options.context.contentResolver.loadThumbnail(item.uri, Size(320, 320), null)
            return ImageFetchResult(bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
        }

        class Factory : Fetcher.Factory<Item> {
            override fun create(data: Item, options: Options, imageLoader: ImageLoader): Fetcher = PreviewFetcher(data, options)
        }
    }

    class PreviewKeyer : Keyer<Item> {
        override fun key(data: Item, options: Options) = data.uri.toString()
    }
}
