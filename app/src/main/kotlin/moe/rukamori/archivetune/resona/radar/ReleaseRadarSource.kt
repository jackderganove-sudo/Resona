/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.radar

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/** The two requests of the radar that the YouTube Music library does not offer. Neither is signed in. */
internal object ReleaseRadarSource {
    private const val NEXT = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false"
    private const val CLIENT_VERSION = "2.20261213.01.00"

    /** The service knows at most about a month ahead. */
    private const val UPCOMING = "https://api.listenbrainz.org/1/explore/fresh-releases/?days=30&past=false&future=true"

    /** Null when the page names no date. The page is asked for in English, so the date can be read. */
    suspend fun releaseDate(
        videoId: String,
        today: LocalDate,
    ): LocalDate? {
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", CLIENT_VERSION).put("hl", "en").put("gl", "US")
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("videoId", videoId)
        val page = request(NEXT, body)
        return ReleaseRadar.parseDate(
            description = (find(page, "attributedDescription") as? JSONObject)?.optString("content"),
            dateText = (find(page, "dateText") as? JSONObject)?.optString("simpleText"),
            today = today,
        )
    }

    suspend fun announced(): List<AnnouncedRelease> {
        val releases = request(UPCOMING).getJSONObject("payload").getJSONArray("releases")
        return (0 until releases.length()).mapNotNull { index ->
            val release = releases.getJSONObject(index)
            val day = runCatching { LocalDate.parse(release.optString("release_date")) }.getOrNull() ?: return@mapNotNull null
            AnnouncedRelease(
                id = release.optString("release_mbid").ifEmpty { return@mapNotNull null },
                title = release.optString("release_name"),
                artistCredit = release.optString("artist_credit_name"),
                cover =
                    release.optLong("caa_id").takeIf { it > 0 }?.let { image ->
                        "https://coverartarchive.org/release/${release.optString("caa_release_mbid")}/$image-250.jpg"
                    },
                type =
                    when (release.optString("release_group_primary_type")) {
                        "Album" -> RadarReleaseType.ALBUM
                        "EP" -> RadarReleaseType.EP
                        "Single" -> RadarReleaseType.SINGLE
                        else -> null
                    },
                releasedOn = day.toEpochDay(),
            )
        }
    }

    private suspend fun request(
        url: String,
        body: JSONObject? = null,
    ): JSONObject =
        runInterruptible(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode} from ${connection.url.host}")
                JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            } finally {
                connection.disconnect()
            }
        }

    private fun find(
        node: Any?,
        key: String,
    ): Any? {
        when (node) {
            is JSONObject -> {
                if (node.has(key)) return node.get(key)
                for (name in node.keys()) find(node.opt(name), key)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) find(node.opt(i), key)?.let { return it }
        }
        return null
    }
}
