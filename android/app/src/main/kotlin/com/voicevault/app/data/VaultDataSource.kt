package com.voicevault.app.data

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.InputStream

/**
 * Lets the player stream an original without downloading all of it first.
 * It asks for at most 4 MB at a time, which keeps every answer under Vercel's response limit,
 * and joins the pieces so the player sees one continuous file.
 */
@OptIn(UnstableApi::class)
class VaultDataSource(private val api: Api) : BaseDataSource(/* isNetwork = */ true) {
    private var uri: Uri? = null
    private var fileId = ""
    private var position = 0L
    private var remaining = 0L
    private var piece: InputStream? = null

    override fun open(dataSpec: DataSpec): Long {
        val size = dataSpec.uri.getQueryParameter("size")!!.toLong()
        if (dataSpec.position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        fileId = dataSpec.uri.lastPathSegment!!
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else dataSpec.length
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (remaining > 0) {
            val input = piece ?: openNextPiece().also { piece = it }
            val count = input.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (count > 0) {
                position += count
                remaining -= count
                bytesTransferred(count)
                return count
            }
            input.close()
            piece = null
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun openNextPiece(): InputStream {
        val endOfPiece = (position / PIECE_SIZE + 1) * PIECE_SIZE - 1
        return api.openPiece(fileId, position, minOf(endOfPiece, position + remaining - 1))
    }

    override fun getUri() = uri

    override fun close() {
        piece?.close()
        piece = null
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }

    class Factory(private val api: Api) : DataSource.Factory {
        override fun createDataSource() = VaultDataSource(api)
    }

    companion object {
        fun uriFor(file: VaultFile): Uri = "vault://files/${file.id}?size=${file.size}".toUri()
    }
}
