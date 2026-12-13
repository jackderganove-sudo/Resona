/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import android.content.Context
import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.resona.ResonaPlaybackLog
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.StreamProtocol
import okhttp3.OkHttpClient

/**
 * Round 17 point 4: SoundCloud tracks play through ExoPlayer like everything else
 * (crossfade, EQ/AutoEq, bass pulse, speaker choice, error log). Items are typed HLS
 * (MediaItemExt), the playlist URL is resolved when ExoPlayer opens it (one track at a
 * time), segments come straight from SoundCloud's CDN without the player disk cache.
 */
object SoundCloudPlayback {
    /** Go+ tracks: only a 30-s preview plays; the player shows a hint and the YouTube search. */
    data class PreviewNotice(val mediaId: String, val query: String)

    private val _preview = MutableStateFlow<PreviewNotice?>(null)
    val preview: StateFlow<PreviewNotice?> = _preview.asStateFlow()

    fun dismissPreview() { _preview.value = null }

    /** CDN hosts of resolved playlists and segments. */
    fun isStreamHost(host: String?): Boolean =
        host != null && (host.endsWith(".soundcloud.cloud") || host.endsWith(".sndcdn.com"))

    fun segmentFactory(okHttp: OkHttpClient): DataSource.Factory = OkHttpDataSource.Factory(okHttp)

    fun dataSourceFactory(context: Context, okHttp: OkHttpClient): DataSource.Factory =
        ResolvingDataSource.Factory(OkHttpDataSource.Factory(okHttp)) { spec -> resolve(context, spec) }

    private fun resolve(context: Context, spec: DataSpec): DataSpec {
        val mediaId = spec.key ?: spec.uri.toString()
        val stream = try {
            runBlocking { ResonaSources.soundcloud.resolveStream(ResonaSources.keyOf(mediaId), setOf(StreamProtocol.HLS)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            val msg = context.getString(messageFor(e.reason))
            ResonaPlaybackLog.record(mediaId, "soundcloud", "resolve", null, "${e.reason}: ${e.message}")
            throw DataSourceException(msg, e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        SourceCapabilityCache.remember(stream.item)
        _preview.value =
            if (stream.item.capabilities.previewOnly) {
                PreviewNotice(mediaId, listOfNotNull(stream.item.subtitle, stream.item.title).joinToString(" "))
            } else {
                null
            }
        val format = stream.formats.first()
        ResonaPlaybackLog.record(
            mediaId, "soundcloud", "success", null,
            "stream resolved (${format.protocol}${if (format.isPreview) ", preview" else ""})",
        )
        return spec.buildUpon()
            .setUri(Uri.parse(format.url))
            .setHttpRequestHeaders(spec.httpRequestHeaders + stream.headers)
            .build()
    }

    fun messageFor(reason: FailureReason): Int =
        when (reason) {
            FailureReason.GEO_BLOCKED -> R.string.resona_soundcloud_error_geo
            FailureReason.NOT_FOUND -> R.string.resona_soundcloud_error_not_found
            FailureReason.RATE_LIMITED -> R.string.resona_soundcloud_error_rate
            FailureReason.NETWORK -> R.string.resona_soundcloud_error_network
            FailureReason.RESTRICTED -> R.string.resona_soundcloud_error_restricted
            else -> R.string.resona_soundcloud_error_extraction
        }
}
