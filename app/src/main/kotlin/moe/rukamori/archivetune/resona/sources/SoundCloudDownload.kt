/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.PlaybackException
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.sources.StreamProtocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * Round 17 point 4c: downloads of full SoundCloud tracks (all of them, Emil 13.12.; Go+ previews never).
 * SoundCloud's own download link needs a login (403 without), so the AAC stream is
 * saved: init segment + all media segments of the HLS playlist, one after another,
 * give a fragmented MP4 that ExoPlayer and the file export (remux to .m4a) read as is.
 */
@UnstableApi
class SoundCloudHlsDownloadDataSource(private val okHttp: OkHttpClient) : BaseDataSource(true) {
    private var parts: List<String> = emptyList()
    private var partIndex = 0
    private var current: Response? = null
    private var stream: InputStream? = null
    private var uri: Uri? = null
    private var headers: Map<String, String> = emptyMap()

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val mediaId = dataSpec.key ?: dataSpec.uri.toString()
        val key = ResonaSources.keyOf(mediaId)
        val stream = try {
            runBlocking {
                // No Go+ previews (asked fresh, not from the UI cache).
                if (!ResonaSources.soundcloud.track(key).item.capabilities.canDownload) {
                    throw DataSourceException("SoundCloud: preview only, not downloadable", null, PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
                }
                ResonaSources.soundcloud.resolveStream(key, setOf(StreamProtocol.HLS))
            }
        } catch (e: DataSourceException) {
            throw e
        } catch (e: Exception) {
            throw IOException("SoundCloud download: ${e.message}", e)
        }
        val playlistUrl = stream.formats.first().url
        headers = stream.headers
        val playlist = get(playlistUrl).use { it.body.string() }
        parts = parsePlaylist(playlistUrl, playlist)
        if (parts.isEmpty()) throw IOException("SoundCloud download: empty playlist")
        uri = Uri.parse(playlistUrl)
        partIndex = 0
        transferStarted(dataSpec)
        // Resumed downloads: skip what is already in the cache.
        var skip = dataSpec.position
        val buffer = ByteArray(16 * 1024)
        while (skip > 0) {
            val n = read(buffer, 0, minOf(buffer.size.toLong(), skip).toInt())
            if (n == C.RESULT_END_OF_INPUT) break
            skip -= n
        }
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            val input = stream ?: run {
                if (partIndex >= parts.size) return C.RESULT_END_OF_INPUT
                val r = get(parts[partIndex++])
                current = r
                r.body.byteStream().also { stream = it }
            }
            val n = input.read(buffer, offset, length)
            if (n > 0) {
                bytesTransferred(n)
                return n
            }
            closeCurrent()
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closeCurrent()
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }

    private fun closeCurrent() {
        runCatching { stream?.close() }
        runCatching { current?.close() }
        stream = null
        current = null
    }

    private fun get(url: String): Response {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val response = okHttp.newCall(request).execute()
        if (!response.isSuccessful) {
            response.close()
            throw IOException("SoundCloud download: HTTP ${response.code}")
        }
        return response
    }

    companion object {
        /** Init segment (EXT-X-MAP) first, then the media segments, as absolute URLs. */
        fun parsePlaylist(baseUrl: String, text: String): List<String> {
            val base = java.net.URI(baseUrl)
            val out = mutableListOf<String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                when {
                    line.startsWith("#EXT-X-MAP:") ->
                        Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)?.let { out += base.resolve(it).toString() }
                    line.isNotEmpty() && !line.startsWith("#") -> out += base.resolve(line).toString()
                }
            }
            return out
        }
    }
}

/**
 * Downloaded SoundCloud tracks play from the download (progressive fMP4 / exported
 * .m4a), not as HLS: drops the HLS type of those items before the real factory sees them.
 */
@UnstableApi
class SourceDownloadAwareMediaSourceFactory(
    private val delegate: MediaSource.Factory,
    private val onItem: (MediaItem) -> Unit = {},
    private val isDownloaded: (String) -> Boolean,
) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        delegate.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        onItem(mediaItem)
        val item =
            if (mediaItem.mediaId.isSoundCloudMediaId() && mediaItem.localConfiguration?.mimeType != null && isDownloaded(mediaItem.mediaId)) {
                mediaItem.buildUpon().setMimeType(null).build()
            } else {
                mediaItem
            }
        return delegate.createMediaSource(item)
    }
}

/** Picks the data source per request (by media id) and forwards everything to it. */
@UnstableApi
class RoutingDataSource(private val select: (DataSpec) -> DataSource.Factory) : DataSource {
    private val listeners = mutableListOf<androidx.media3.datasource.TransferListener>()
    private var delegate: DataSource? = null

    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = select(dataSpec).createDataSource()
        listeners.forEach(source::addTransferListener)
        delegate = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkNotNull(delegate).read(buffer, offset, length)

    override fun getUri(): Uri? = delegate?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()

    override fun close() {
        val d = delegate
        delegate = null
        d?.close()
    }
}
