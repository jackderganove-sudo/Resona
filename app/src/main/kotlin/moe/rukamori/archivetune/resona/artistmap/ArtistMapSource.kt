/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.artistmap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.body.BrowseBody
import moe.rukamori.archivetune.innertube.models.response.BrowseResponse
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the similar artists from the artist pages of YouTube Music.
 *
 * Some of YouTube's servers leave whole shelves out of these pages, the similar artists too. Which server answers
 * is settled per connection (measured 2027-01-01: about 6 of 10 connections never got the list, the others always),
 * and the library keeps its connection open. So when the list is missing, this asks again over new connections.
 */
internal object ArtistMapSource {
    private const val NEW_CONNECTIONS = 8

    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

    /** The artist as their own page describes them, and the similar artists; empty when none were named. */
    suspend fun read(
        id: String,
        page: suspend (String) -> ArtistPage = { YouTube.artist(it).getOrThrow() },
        itemsOverNewConnection: suspend (String) -> List<YTItem> = ::requestItems,
    ): Pair<MapArtist, List<MapArtist>> {
        val first = page(id)
        val artist = MapArtist(id, first.artist.title, first.artist.thumbnail, first.artist.radioEndpoint)
        var similar = first.sections.flatMap { it.items }.similarArtists()
        var asked = 0
        while (similar.isEmpty() && asked++ < NEW_CONNECTIONS) {
            similar =
                try {
                    itemsOverNewConnection(id).similarArtists()
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    // The page itself was read, so the map can go on without the list.
                    break
                }
        }
        return artist to similar
    }

    private fun List<YTItem>.similarArtists() =
        filterIsInstance<ArtistItem>().map { MapArtist(it.id, it.title, it.thumbnail, it.radioEndpoint) }

    /** Everything on the artist page. Not signed in: the similar artists are the same for everybody. */
    private suspend fun requestItems(id: String): List<YTItem> {
        val client = YouTubeClient.WEB_REMIX
        val body = BrowseBody(client.toContext(YouTube.locale, null, null), id, null, null)
        val answer =
            runInterruptible(Dispatchers.IO) {
                val url = URL(client.requestApiUrl("browse") + "?prettyPrint=false")
                val connection = (YouTube.proxy?.let(url::openConnection) ?: url.openConnection()) as HttpURLConnection
                try {
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 15_000
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    // The next request must not land on the same server.
                    connection.setRequestProperty("Connection", "close")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.setRequestProperty("User-Agent", client.userAgent)
                    connection.outputStream.use { it.write(json.encodeToString(body).toByteArray()) }
                    if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode} from ${url.host}")
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
            }
        return json
            .decodeFromString<BrowseResponse>(answer)
            .contents
            ?.singleColumnBrowseResultsRenderer
            ?.tabs
            ?.firstOrNull()
            ?.tabRenderer
            ?.content
            ?.sectionListRenderer
            ?.contents
            .orEmpty()
            .mapNotNull(ArtistPage::fromSectionListRendererContent)
            .flatMap { it.items }
    }
}
