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
import moe.rukamori.archivetune.playback.ChunkedDataSource
import moe.rukamori.archivetune.resona.ResonaPlaybackLog
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.MixSection
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.StreamProtocol
import okhttp3.OkHttpClient

/**
 * Round 17 point 2: Mixcloud plays through Resona's own ExoPlayer pipeline, so
 * crossfade, EQ/AutoEq, bass pulse, speaker choice and the error log work for mixes.
 *
 * The stream is resolved when ExoPlayer opens the item (one mix per playback, nothing
 * prefetched), plain HTTP m4a in 5 MB ranges (Mixcloud throttles larger requests).
 * Nothing goes into the player's disk cache: no offline copies of Mixcloud audio.
 */
object MixcloudPlayback {
    private const val CHUNK = 5L * 1024 * 1024

    /** Last failure per media id; the player shows the message and offers the widget. */
    data class Failure(val mediaId: String, val reason: FailureReason, val message: String, val widgetFallback: Boolean)

    private val _failure = MutableStateFlow<Failure?>(null)
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    /** Sections of mixes resolved during this session (tracklist in the player). */
    private val _sections = MutableStateFlow<Map<String, List<MixSection>>>(emptyMap())
    val sections: StateFlow<Map<String, List<MixSection>>> = _sections.asStateFlow()

    fun clearFailure(mediaId: String) {
        if (_failure.value?.mediaId == mediaId) _failure.value = null
    }

    fun dataSourceFactory(context: Context, okHttp: OkHttpClient): DataSource.Factory {
        val http = OkHttpDataSource.Factory(okHttp)
        val chunked = DataSource.Factory { ChunkedDataSource(http.createDataSource(), CHUNK) }
        return ResolvingDataSource.Factory(chunked) { spec -> resolve(context, spec) }
    }

    private fun resolve(context: Context, spec: DataSpec): DataSpec {
        val mediaId = spec.key ?: spec.uri.toString()
        val key = ResonaSources.keyOf(mediaId)
        val stream = try {
            runBlocking { ResonaSources.mixcloud.resolveStream(key) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            val msg = context.getString(messageFor(e.reason))
            _failure.value = Failure(mediaId, e.reason, msg, e.widgetFallbackUseful || e.reason == FailureReason.RATE_LIMITED)
            ResonaPlaybackLog.record(mediaId, "mixcloud", "resolve", null, "${e.reason}: ${e.message}")
            throw DataSourceException(msg, e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        _sections.value = _sections.value + (mediaId to stream.item.sections)
        val format = stream.formats.firstOrNull { it.protocol == StreamProtocol.HTTP }
            ?: run {
                val msg = context.getString(R.string.resona_mixcloud_error_extraction)
                _failure.value = Failure(mediaId, FailureReason.EXTRACTION_FAILED, msg, true)
                ResonaPlaybackLog.record(mediaId, "mixcloud", "resolve", null, "no progressive stream")
                throw DataSourceException(msg, null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }
        clearFailure(mediaId)
        ResonaPlaybackLog.record(mediaId, "mixcloud", "success", null, "stream resolved (${format.protocol})")
        return spec.buildUpon()
            .setUri(Uri.parse(format.url))
            .setHttpRequestHeaders(spec.httpRequestHeaders + stream.headers)
            .build()
    }

    fun messageFor(reason: FailureReason): Int =
        when (reason) {
            FailureReason.GEO_BLOCKED -> R.string.resona_mixcloud_error_geo
            FailureReason.REPEAT_PLAY_LIMIT -> R.string.resona_mixcloud_error_repeat
            FailureReason.LOGIN_REQUIRED -> R.string.resona_mixcloud_error_login
            FailureReason.NOT_FOUND -> R.string.resona_mixcloud_error_not_found
            FailureReason.RATE_LIMITED -> R.string.resona_mixcloud_error_rate
            FailureReason.NETWORK -> R.string.resona_mixcloud_error_network
            else -> R.string.resona_mixcloud_error_extraction
        }
}
