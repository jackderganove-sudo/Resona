/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.songtree

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import moe.rukamori.archivetune.BuildConfig
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

/**
 * MusicBrainz for who made what, ListenBrainz for how often a recording is heard.
 * Neither needs an account; only title and artist or their ids are sent.
 */
internal object SongTreeSource {
    private const val MUSICBRAINZ = "https://musicbrainz.org/ws/2"
    private const val LISTENBRAINZ = "https://api.listenbrainz.org/1"

    /** MusicBrainz allows one request per second and address. */
    private const val GAP_MS = 1_100L

    /** It answers 503 whenever it is busy, often several times in a row. */
    private const val ATTEMPTS = 10
    private const val LISTENBRAINZ_ATTEMPTS = 3
    private const val PAGE = 100
    private const val POPULARITY_BATCH = 1_000
    private const val METADATA_BATCH = 50

    private val turn = Mutex()
    private var lastRequest = 0L

    /** Hits are best first, but "Coolio feat. L.V." comes after a hundred reissues by "Coolio", so up to two pages. */
    suspend fun search(query: String): List<JsonObject> {
        val first = musicBrainz("recording", "query" to query, "limit" to "$PAGE")
        if ((first.long("count") ?: 0) <= PAGE) return first.objects("recordings")
        val second = musicBrainz("recording", "query" to query, "limit" to "$PAGE", "offset" to "$PAGE")
        return first.objects("recordings") + second.objects("recordings")
    }

    /** Null when the recording is gone. */
    suspend fun recording(id: String): JsonObject? =
        try {
            musicBrainz("recording/$id", "inc" to "artist-credits+artist-rels+recording-rels+work-rels+work-level-rels")
        } catch (_: FileNotFoundException) {
            null
        }

    /** The recordings of a work; famous songs have many hundreds, so at most [pages] pages of them. */
    suspend fun recordingsOf(
        workId: String,
        pages: Int,
    ): List<JsonObject> {
        val found = mutableListOf<JsonObject>()
        for (page in 0 until pages) {
            val answer =
                musicBrainz(
                    "recording",
                    "work" to workId,
                    "inc" to "artist-credits+artist-rels+recording-rels+work-rels",
                    "limit" to "$PAGE",
                    "offset" to "${page * PAGE}",
                )
            found += answer.objects("recordings")
            if (found.size >= (answer.long("recording-count") ?: 0)) break
        }
        return found
    }

    suspend fun producedBy(personId: String): JsonObject = musicBrainz("artist/$personId", "inc" to "recording-rels+artist-credits")

    suspend fun writtenBy(
        personId: String,
        pages: Int,
    ): List<WrittenWork> {
        val found = mutableListOf<WrittenWork>()
        for (page in 0 until pages) {
            val answer = musicBrainz("work", "query" to "arid:$personId", "limit" to "$PAGE", "offset" to "${page * PAGE}")
            found += SongTreeRules.written(personId, answer)
            if ((page + 1) * PAGE >= (answer.long("count") ?: 0)) break
        }
        return found
    }

    /** How often each recording was heard by ListenBrainz users; unknown ones are left out. */
    suspend fun listens(recordingIds: Collection<String>): Map<String, Long> =
        recordingIds
            .distinct()
            .chunked(POPULARITY_BATCH)
            .flatMap { batch ->
                (listenBrainz("popularity/recording", ids(batch)) as? JsonArray).orEmpty().mapNotNull { entry ->
                    val recording = entry as? JsonObject ?: return@mapNotNull null
                    val id = recording.text("recording_mbid") ?: return@mapNotNull null
                    recording.long("total_listen_count")?.let { id to it }
                }
            }.toMap()

    /** Title, artist and year of many recordings at once. */
    suspend fun songs(recordingIds: Collection<String>): List<TreeSong> =
        recordingIds.distinct().chunked(METADATA_BATCH).flatMap { batch ->
            val body = JsonObject(ids(batch) + ("inc" to JsonPrimitive("artist release")))
            (listenBrainz("metadata/recording/", body) as? JsonObject).orEmpty().mapNotNull { (id, entry) ->
                val about = entry as? JsonObject ?: return@mapNotNull null
                TreeSong(
                    recordingId = id,
                    title = about.obj("recording")?.text("name") ?: return@mapNotNull null,
                    artist = about.obj("artist")?.text("name") ?: return@mapNotNull null,
                    year =
                        about
                            .obj("recording")
                            ?.text("first_release_date")
                            ?.take(4)
                            ?.toIntOrNull(),
                )
            }
        }

    private fun ids(batch: List<String>) = JsonObject(mapOf("recording_mbids" to JsonArray(batch.map(::JsonPrimitive))))

    private suspend fun listenBrainz(
        path: String,
        body: JsonObject,
    ): JsonElement {
        repeat(LISTENBRAINZ_ATTEMPTS - 1) {
            try {
                return request("$LISTENBRAINZ/$path", body)
            } catch (exception: UnknownHostException) {
                throw exception
            } catch (_: IOException) {
                delay(GAP_MS)
            }
        }
        return request("$LISTENBRAINZ/$path", body)
    }

    private suspend fun musicBrainz(
        path: String,
        vararg parameters: Pair<String, String>,
    ): JsonObject {
        // The "+" between the wanted parts has to stay a plus.
        val query =
            (parameters.toList() + ("fmt" to "json")).joinToString("&") { (name, value) ->
                "$name=" + if (name == "inc") value else URLEncoder.encode(value, "UTF-8")
            }
        var failure: IOException? = null
        repeat(ATTEMPTS) {
            try {
                return turn.withLock {
                    delay(lastRequest + GAP_MS - System.currentTimeMillis())
                    try {
                        request("$MUSICBRAINZ/$path?$query") as JsonObject
                    } finally {
                        lastRequest = System.currentTimeMillis()
                    }
                }
            } catch (exception: FileNotFoundException) {
                throw exception
            } catch (exception: UnknownHostException) {
                // Offline: trying again only makes the user wait.
                throw exception
            } catch (exception: IOException) {
                failure = exception
            }
        }
        throw failure ?: IOException("MusicBrainz did not answer")
    }

    private suspend fun request(
        url: String,
        body: JsonObject? = null,
    ): JsonElement =
        runInterruptible(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "Resona/${BuildConfig.VERSION_NAME}")
                connection.setRequestProperty("Accept", "application/json")
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                when (val code = connection.responseCode) {
                    200 -> Json.parseToJsonElement(connection.inputStream.bufferedReader().use { it.readText() })
                    404 -> throw FileNotFoundException(connection.url.path)
                    else -> throw IOException("HTTP $code from ${connection.url.host}")
                }
            } finally {
                connection.disconnect()
            }
        }
}
