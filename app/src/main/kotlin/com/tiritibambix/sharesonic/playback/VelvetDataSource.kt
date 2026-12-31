package com.tiritibambix.sharesonic.playback

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.tiritibambix.sharesonic.data.VelvetSession

/**
 * Opens audio streams with a working token. A queued track keeps the token it was queued
 * with in its URL; when the server refuses it (401), the stream is reopened with a valid
 * one instead of failing the track.
 */
class VelvetDataSource private constructor(private val upstream: DataSource) : DataSource {

    class Factory(context: Context) : DataSource.Factory {
        private val upstream = DefaultDataSource.Factory(context)
        override fun createDataSource(): DataSource = VelvetDataSource(upstream.createDataSource())
    }

    override fun open(dataSpec: DataSpec): Long =
        try {
            upstream.open(dataSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            val renewed = (if (e.responseCode == 401) withNewToken(dataSpec.uri) else null) ?: throw e
            upstream.close() // a data source must be closed after a failed open
            upstream.open(dataSpec.withUri(renewed))
        }

    /** [uri] with a valid token, or null when it isn't a `/media/...?token=` URL or there is none. */
    private fun withNewToken(uri: Uri): Uri? {
        if (uri.path?.contains("/media/") != true) return null
        val refused = uri.getQueryParameter("token") ?: return null
        val token = VelvetSession.renewBlocking(uri.toString(), refused) ?: return null
        return uri.buildUpon().clearQuery().appendQueryParameter("token", token).build()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        upstream.read(buffer, offset, length)

    override fun addTransferListener(transferListener: TransferListener) =
        upstream.addTransferListener(transferListener)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()
}
