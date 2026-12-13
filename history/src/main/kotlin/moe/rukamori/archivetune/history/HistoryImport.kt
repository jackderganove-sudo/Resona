package moe.rukamori.archivetune.history

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * Round 18 point 3: history import. Parsers for Last.fm (CSV export, API pages), Spotify
 * ("Extended streaming history" JSON) and Google Takeout (watch-history.json / .html,
 * YouTube Music entries only). Twin of HistoryImport.swift with the same test files
 * (made-up entries, never real exports).
 */
object HistoryImport {
    enum class Source(val key: String) {
        LASTFM("lastfm"),
        SPOTIFY("spotify"),
        YOUTUBE("youtube"),
        ;

        companion object {
            fun of(key: String): Source? = entries.firstOrNull { it.key == key }
        }
    }

    /** One play from an export. [timeMs] is UTC epoch milliseconds of the start. */
    data class Entry(
        val timeMs: Long,
        val title: String,
        val artist: String,
        val album: String? = null,
        val playedMs: Long? = null,
        val durationMs: Long? = null,
        val skipped: Boolean = false,
        val videoId: String? = null,
    )

    /** [ignored]: podcasts, videos that are not music, ads, removed videos, broken lines. */
    data class Parsed(
        val entries: List<Entry>,
        val ignored: Int,
    )

    /** Plays shorter than this from an export are skips (Spotify logs every start). */
    const val IMPORT_SKIP_MS = 30_000L

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ---------------------------------------------------------------- Last.fm

    /**
     * Last.fm CSV. Known layouts: lastfm.ghan.nl (`uts,utc_time,artist,artist_mbid,album,
     * album_mbid,track,track_mbid`), lastfm-to-csv without header (`artist,album,track,date`)
     * and any header naming artist, track/title and a time column.
     */
    fun parseLastFmCsv(text: String): Parsed {
        val rows = Csv.parse(text).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return Parsed(emptyList(), 0)
        val header = rows.first().map { it.trim().lowercase() }
        val hasHeader = header.contains("artist") && header.any { it in TRACK_COLUMNS }
        val artistCol: Int
        val trackCol: Int
        val albumCol: Int
        val timeCols: List<Int>
        if (hasHeader) {
            artistCol = header.indexOf("artist")
            trackCol = header.indexOfFirst { it in TRACK_COLUMNS }
            albumCol = header.indexOf("album")
            timeCols = TIME_COLUMNS.map { header.indexOf(it) }.filter { it >= 0 }
        } else {
            artistCol = 0
            albumCol = 1
            trackCol = 2
            timeCols = listOf(3)
        }
        var ignored = 0
        val out = ArrayList<Entry>()
        for (row in if (hasHeader) rows.drop(1) else rows) {
            val artist = row.getOrNull(artistCol)?.trim().orEmpty()
            val title = row.getOrNull(trackCol)?.trim().orEmpty()
            val time = timeCols.firstNotNullOfOrNull { c -> row.getOrNull(c)?.let(::parseLastFmTime) }
            if (artist.isEmpty() || title.isEmpty() || time == null) {
                ignored++
                continue
            }
            out += Entry(time, title, artist, row.getOrNull(albumCol)?.trim()?.ifEmpty { null })
        }
        return Parsed(out, ignored)
    }

    private val TRACK_COLUMNS = setOf("track", "title", "name", "track_name")
    private val TIME_COLUMNS = listOf("uts", "timestamp", "date", "utc_time", "time")

    private val lastFmFormats =
        listOf("d MMM yyyy HH:mm", "d MMM yyyy, HH:mm", "dd MMM yyyy HH:mm", "dd MMM yyyy, HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")
            .map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH) }

    fun parseLastFmTime(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        s.toLongOrNull()?.let { n -> return if (n > 100_000_000_000L) n else n * 1000 }
        runCatching { return Instant.parse(s).toEpochMilli() }
        for (f in lastFmFormats) {
            runCatching { return LocalDateTime.parse(s, f).toInstant(ZoneOffset.UTC).toEpochMilli() }
        }
        return null
    }

    /**
     * Last.fm JSON: one `user.getRecentTracks` page, an array of such pages, or an array of
     * track objects. The track playing right now (no date) is left out.
     */
    fun parseLastFmJson(text: String): Parsed {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return Parsed(emptyList(), 1)
        val tracks = ArrayList<JsonObject>()
        fun collect(e: JsonElement) {
            when (e) {
                is JsonArray -> e.forEach(::collect)
                is JsonObject -> {
                    val recent = e["recenttracks"] as? JsonObject
                    when {
                        recent != null -> collect(recent["track"] ?: JsonArray(emptyList()))
                        e.containsKey("name") || e.containsKey("track") -> tracks += e
                    }
                }
                else -> Unit
            }
        }
        collect(root)
        var ignored = 0
        val out = ArrayList<Entry>()
        for (t in tracks) {
            val nowPlaying = (t["@attr"] as? JsonObject)?.str("nowplaying") == "true"
            val title = t.str("name") ?: t.str("track")
            val artist = t.textOf("artist")
            val time =
                (t["date"] as? JsonObject)?.str("uts")?.let(::parseLastFmTime)
                    ?: t.str("uts")?.let(::parseLastFmTime)
                    ?: t.str("date")?.let(::parseLastFmTime)
                    ?: t.str("timestamp")?.let(::parseLastFmTime)
            if (nowPlaying) continue
            if (title.isNullOrBlank() || artist.isNullOrBlank() || time == null) {
                ignored++
                continue
            }
            out += Entry(time, title.trim(), artist.trim(), t.textOf("album")?.trim()?.ifEmpty { null })
        }
        return Parsed(out, ignored)
    }

    /** Total pages of a `user.getRecentTracks` answer (for the username import). */
    fun lastFmTotalPages(text: String): Int? {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val attr = (root["recenttracks"] as? JsonObject)?.get("@attr") as? JsonObject ?: return null
        return attr.str("totalPages")?.toIntOrNull()
    }

    // ---------------------------------------------------------------- Spotify

    /**
     * Spotify "Extended streaming history" (Streaming_History_Audio_*.json). `ts` is when the
     * play ended, so the start is `ts − ms_played`. Podcasts and audiobooks are left out.
     */
    fun parseSpotify(text: String): Parsed {
        val root = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return Parsed(emptyList(), 1)
        var ignored = 0
        val out = ArrayList<Entry>()
        for (e in root) {
            val o = e as? JsonObject
            val title = o?.str("master_metadata_track_name")
            val artist = o?.str("master_metadata_album_artist_name")
            val end = o?.str("ts")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            val played = (o?.get("ms_played") as? JsonPrimitive)?.longOrNull
            if (o == null || title.isNullOrBlank() || artist.isNullOrBlank() || end == null || played == null) {
                ignored++
                continue
            }
            val skippedFlag = (o["skipped"] as? JsonPrimitive)?.booleanOrNull == true
            out +=
                Entry(
                    timeMs = end - played,
                    title = title.trim(),
                    artist = artist.trim(),
                    album = o.str("master_metadata_album_album_name")?.trim()?.ifEmpty { null },
                    playedMs = played,
                    skipped = skippedFlag || played < IMPORT_SKIP_MS,
                )
        }
        return Parsed(out.sortedBy { it.timeMs }, ignored)
    }

    // ---------------------------------------------------------------- Google Takeout

    private val videoIdRegex = Regex("""[?&]v=([A-Za-z0-9_-]{11})""")

    fun videoIdOf(url: String?): String? = url?.let { videoIdRegex.find(it)?.groupValues?.get(1) }

    /** "Watched X", "X angesehen", "„X“ angesehen" → "X". */
    fun cleanTakeoutTitle(raw: String): String {
        var s = raw.trim()
        for (p in listOf("Watched ", "Angesehen: ", "Vu ", "Visto ")) if (s.startsWith(p)) s = s.removePrefix(p)
        if (s.endsWith(" angesehen")) s = s.removeSuffix(" angesehen")
        return s.trim().trim('„', '“', '"', '”').trim()
    }

    fun cleanTakeoutArtist(raw: String?): String = raw?.trim()?.removeSuffix(" - Topic")?.trim().orEmpty()

    private fun isMusic(header: String?, url: String?): Boolean =
        header == "YouTube Music" || url?.contains("music.youtube.com") == true

    /** watch-history.json from Google Takeout: only YouTube Music entries, ads left out. */
    fun parseTakeoutJson(text: String): Parsed {
        val root = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return Parsed(emptyList(), 1)
        var ignored = 0
        val out = ArrayList<Entry>()
        for (e in root) {
            val o = e as? JsonObject
            val url = o?.str("titleUrl")
            val details = (o?.get("details") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("name") }.orEmpty()
            val videoId = videoIdOf(url)
            val time = o?.str("time")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            if (o == null || !isMusic(o.str("header"), url) || details.any { it.contains("Ads", true) || it.contains("Anzeigen", true) } ||
                videoId == null || time == null
            ) {
                ignored++
                continue
            }
            val artist = ((o["subtitles"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("name")
            out += Entry(time, cleanTakeoutTitle(o.str("title").orEmpty()), cleanTakeoutArtist(artist), videoId = videoId)
        }
        return Parsed(out.sortedBy { it.timeMs }, ignored)
    }

    private val takeoutDateFormats =
        listOf(
            "MMM d, yyyy, h:mm:ss a",
            "d MMM yyyy, HH:mm:ss",
            "dd.MM.yyyy, HH:mm:ss",
            "d.M.yyyy, HH:mm:ss",
        ).map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH) }

    /** "Dec 13, 2026, 8:00:00 PM CET" / "13.12.2026, 20:00:00 MEZ"; the zone name is ignored. */
    fun parseTakeoutHtmlTime(raw: String, zone: ZoneId): Long? {
        val s = raw.replace(' ', ' ').replace(' ', ' ').trim()
        val noZone = s.replace(Regex("""\s+[A-Za-z]{2,5}([+-]\d{1,2}(:\d{2})?)?$"""), "").trim()
        for (candidate in listOf(s, noZone)) {
            for (f in takeoutDateFormats) {
                runCatching { return LocalDateTime.parse(candidate, f).atZone(zone).toInstant().toEpochMilli() }
            }
        }
        return null
    }

    /** watch-history.html from Google Takeout (older exports and the default format). */
    fun parseTakeoutHtml(html: String, zone: ZoneId = ZoneId.systemDefault()): Parsed {
        var ignored = 0
        val out = ArrayList<Entry>()
        val cells = html.split("<div class=\"outer-cell").drop(1)
        val headerRegex = Regex("""mdl-typography--title">(.*?)<br""", RegexOption.DOT_MATCHES_ALL)
        val linkRegex = Regex("""<a href="([^"]*)">(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        for (cell in cells) {
            val header = headerRegex.find(cell)?.groupValues?.get(1)?.let(::unescape)?.trim()
            val content = cell.substringAfter("content-cell", "").substringAfter(">", "").substringBefore("</div>")
            val links = linkRegex.findAll(content).toList()
            val url = links.firstOrNull()?.groupValues?.get(1)?.let(::unescape)
            val videoId = videoIdOf(url)
            val timeText = unescape(content.trim().removeSuffix("<br>").substringAfterLast("<br>")).trim()
            val time = parseTakeoutHtmlTime(timeText, zone)
            if (!isMusic(header, url) || videoId == null || time == null || cell.contains("Google Ads") || cell.contains("Google Anzeigen")) {
                ignored++
                continue
            }
            val title = unescape(links[0].groupValues[2]).trim()
            val artist = links.getOrNull(1)?.groupValues?.get(2)?.let(::unescape)
            out += Entry(time, title, cleanTakeoutArtist(artist), videoId = videoId)
        }
        return Parsed(out.sortedBy { it.timeMs }, ignored)
    }

    private fun unescape(s: String): String =
        s.replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
            .replace("&amp;", "&")

    // ---------------------------------------------------------------- detection

    enum class Format { LASTFM_CSV, LASTFM_JSON, SPOTIFY_JSON, TAKEOUT_JSON, TAKEOUT_HTML }

    /** Which parser fits a file, from its name and first kilobytes. */
    fun detect(fileName: String, head: String): Format? {
        val name = fileName.lowercase()
        val h = head.trimStart()
        return when {
            h.startsWith("<") || name.endsWith(".html") || name.endsWith(".htm") -> Format.TAKEOUT_HTML
            h.startsWith("[") || h.startsWith("{") ->
                when {
                    h.contains("\"ms_played\"") || h.contains("master_metadata") -> Format.SPOTIFY_JSON
                    h.contains("\"titleUrl\"") || h.contains("\"header\"") -> Format.TAKEOUT_JSON
                    h.contains("recenttracks") || h.contains("\"artist\"") -> Format.LASTFM_JSON
                    else -> null
                }
            name.endsWith(".csv") || h.contains(",") -> Format.LASTFM_CSV
            else -> null
        }
    }

    fun parse(format: Format, text: String, zone: ZoneId = ZoneId.systemDefault()): Parsed =
        when (format) {
            Format.LASTFM_CSV -> parseLastFmCsv(text)
            Format.LASTFM_JSON -> parseLastFmJson(text)
            Format.SPOTIFY_JSON -> parseSpotify(text)
            Format.TAKEOUT_JSON -> parseTakeoutJson(text)
            Format.TAKEOUT_HTML -> parseTakeoutHtml(text, zone)
        }

    fun sourceOf(format: Format): Source =
        when (format) {
            Format.LASTFM_CSV, Format.LASTFM_JSON -> Source.LASTFM
            Format.SPOTIFY_JSON -> Source.SPOTIFY
            Format.TAKEOUT_JSON, Format.TAKEOUT_HTML -> Source.YOUTUBE
        }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    /** Last.fm gives artist/album either as text or as `{"#text": …}` / `{"name": …}`. */
    private fun JsonObject.textOf(key: String): String? =
        when (val v = this[key]) {
            is JsonPrimitive -> if (v is JsonNull) null else v.content
            is JsonObject -> v.str("#text") ?: v.str("name")
            else -> null
        }

    /** Minimal RFC 4180 CSV reader (quotes, doubled quotes, line breaks in quotes). */
    internal object Csv {
        fun parse(text: String): List<List<String>> {
            val rows = ArrayList<List<String>>()
            var row = ArrayList<String>()
            val field = StringBuilder()
            var quoted = false
            var i = 0
            val s = text.removePrefix("﻿")
            while (i < s.length) {
                val c = s[i]
                if (quoted) {
                    if (c == '"') {
                        if (i + 1 < s.length && s[i + 1] == '"') {
                            field.append('"')
                            i++
                        } else {
                            quoted = false
                        }
                    } else {
                        field.append(c)
                    }
                } else {
                    when (c) {
                        '"' -> quoted = true
                        ',' -> {
                            row += field.toString()
                            field.clear()
                        }
                        '\n', '\r' -> {
                            if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                            row += field.toString()
                            field.clear()
                            rows += row
                            row = ArrayList()
                        }
                        else -> field.append(c)
                    }
                }
                i++
            }
            if (field.isNotEmpty() || row.isNotEmpty()) {
                row += field.toString()
                rows += row
            }
            return rows
        }
    }
}
