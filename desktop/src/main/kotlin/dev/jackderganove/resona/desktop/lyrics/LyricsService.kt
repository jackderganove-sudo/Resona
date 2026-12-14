package dev.jackderganove.resona.desktop.lyrics

import dev.jackderganove.resona.desktop.data.Paths
import dev.jackderganove.resona.desktop.data.Settings
import dev.jackderganove.resona.desktop.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.resona.LyricsTempo
import java.io.File
import java.security.MessageDigest

/**
 * All lyrics providers of the Android app (the same :lyrics:* modules). They are asked in
 * parallel; the result with the best sync (word > line > plain) wins, ties by the user's order.
 * Own versions (editor, self-sync, AI sync) always win. Results are cached on disk.
 */
class LyricsService(private val settings: Settings) {
    data class Provider(val id: String, val name: String, val fetch: suspend (Track, Int) -> Result<String>)

    val providers: List<Provider> =
        listOf(
            Provider("betterlyrics", "BetterLyrics") { t, d -> moe.rukamori.archivetune.betterlyrics.BetterLyrics.getLyrics(title = t.title, artist = firstArtist(t), album = t.album, durationSeconds = d) },
            Provider("youlyplus", "YouLyPlus") { t, d -> moe.rukamori.archivetune.youlyplus.YouLyPlus.getLyrics(title = t.title, artist = firstArtist(t), album = t.album, durationSeconds = d) },
            Provider("lrcred", "lrc.red") { t, d -> moe.rukamori.archivetune.lrcred.LrcRed.getLyrics(title = t.title, artist = firstArtist(t), durationSeconds = d) },
            Provider("binimum", "Binimum") { t, d -> moe.rukamori.archivetune.binimum.BinimumLyrics.getLyrics(title = t.title, artist = firstArtist(t), album = t.album, durationSeconds = d) },
            Provider("unison", "Unison") { t, d -> moe.rukamori.archivetune.unison.Unison.getLyrics(videoId = t.id, title = t.title, artist = firstArtist(t), album = t.album, durationSeconds = d).map { it.lyrics } },
            Provider("applemusic", "Apple Music (Paxsenix)") { t, d -> moe.rukamori.archivetune.paxsenix.PaxsenixLyrics.getAppleMusicLyrics(t.title, firstArtist(t), d) },
            Provider("musixmatch", "Musixmatch (Paxsenix)") { t, d -> moe.rukamori.archivetune.paxsenix.PaxsenixLyrics.getMusixmatchLyrics(t.title, firstArtist(t), d) },
            Provider("spotify", "Spotify (Paxsenix)") { t, d -> moe.rukamori.archivetune.paxsenix.PaxsenixLyrics.getSpotifyLyrics(t.title, firstArtist(t), d) },
            Provider("paxsenix", "Paxsenix") { t, d -> moe.rukamori.archivetune.paxsenix.PaxsenixLyrics.getLyrics(t.title, firstArtist(t), d) },
            Provider("lrclib", "LrcLib") { t, d -> moe.rukamori.archivetune.lrclib.LrcLib.getLyrics(t.title, firstArtist(t), d) },
            Provider("simpmusic", "SimpMusic") { t, d -> moe.rukamori.archivetune.simpmusic.SimpMusicLyrics.getLyrics(videoId = t.id, duration = d) },
            Provider("kugou", "KuGou") { t, d -> moe.rukamori.archivetune.kugou.KuGou.getLyrics(t.title, firstArtist(t), d) },
            Provider("youtube", "YouTube Music") { t, _ ->
                runCatching {
                    val next = YouTube.next(WatchEndpoint(videoId = t.id)).getOrThrow()
                    YouTube.lyrics(next.lyricsEndpoint ?: error("no lyrics endpoint")).getOrThrow() ?: error("no lyrics")
                }
            },
            Provider("megalobiz", "Megalobiz") { t, _ -> moe.rukamori.archivetune.megalobiz.MegalobizLyrics.getLyrics(title = t.title, artist = firstArtist(t)) },
        )

    private fun firstArtist(t: Track) = t.artists.split(",", "&", " feat.", " ft.").first().trim()

    fun enabled(id: String): Boolean = settings.bool("lyrics.$id", true)

    fun setEnabled(id: String, on: Boolean) = settings.setBool("lyrics.$id", on)

    private val cacheDir get() = File(Paths.cacheDir, "lyrics").apply { mkdirs() }
    private val ownDir get() = File(Paths.dataDir, "own-lyrics").apply { mkdirs() }

    private fun hash(id: String) = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }

    fun own(id: String): Lyrics? = File(ownDir, hash(id) + ".lrc").takeIf { it.isFile }?.readText()?.let { LyricsParser.parse(it, OWN) }

    fun saveOwn(id: String, raw: String) {
        val f = File(ownDir, hash(id) + ".lrc")
        val tmp = File(ownDir, f.name + ".tmp")
        tmp.writeText(raw)
        tmp.renameTo(f)
    }

    fun removeOwn(id: String) {
        File(ownDir, hash(id) + ".lrc").delete()
    }

    /**
     * Lyrics for [t]: own version, cache, then providers. Speed variants ("sped up", "slowed")
     * get their lyrics scaled like on Android (LyricsTempo).
     */
    suspend fun load(t: Track, refresh: Boolean = false): Lyrics? =
        withContext(Dispatchers.IO) {
            own(t.id)?.let { return@withContext it }
            val cache = File(cacheDir, hash(t.id) + ".txt")
            if (!refresh && cache.isFile) {
                val provider = cache.useLines { it.firstOrNull() }.orEmpty()
                val body = cache.readText().substringAfter('\n')
                if (body.isBlank()) return@withContext null
                return@withContext LyricsParser.parse(body, provider)
            }
            val variant = LyricsTempo.isSpeedVariant(t.title)
            val query = if (variant) t.copy(title = LyricsTempo.cleanTitle(t.title)) else t
            val duration = ((t.durationMs ?: 0L) / 1000).toInt().takeIf { it > 0 } ?: -1
            val best = fetchBest(query, duration)
            var raw = best?.second
            if (raw != null && variant && duration > 0) {
                raw = runCatching { LyricsTempo.adjusted(raw!!, duration.toDouble(), null, true) }.getOrDefault(raw)
            }
            cache.writeText((best?.first ?: "") + "\n" + (raw ?: ""))
            raw?.let { LyricsParser.parse(it, best!!.first) }
        }

    private suspend fun fetchBest(t: Track, duration: Int): Pair<String, String>? =
        coroutineScope {
            val active = providers.filter { enabled(it.id) && (it.id != "youtube" && it.id != "simpmusic" && it.id != "unison" || t.source == "youtube") }
            val results =
                active.map { p ->
                    async {
                        val r = withTimeoutOrNull(10_000) { runCatching { p.fetch(t, duration).getOrNull() }.getOrNull() }
                        r?.takeIf { it.isNotBlank() }?.let { p to LyricsParser.parse(it, p.name, estimateWords = false) }
                    }
                }.mapNotNull { it.await() }
            val rank = results.sortedWith(compareByDescending<Pair<Provider, Lyrics>> { it.second.level.ordinal }.thenBy { active.indexOf(it.first) })
            rank.firstOrNull()?.let { it.first.name to it.second.raw }
        }

    /** All candidates (for "choose other lyrics"). */
    suspend fun candidates(t: Track): List<Lyrics> =
        coroutineScope {
            val duration = ((t.durationMs ?: 0L) / 1000).toInt().takeIf { it > 0 } ?: -1
            providers.filter { enabled(it.id) }.map { p ->
                async { withTimeoutOrNull(10_000) { runCatching { p.fetch(t, duration).getOrNull() }.getOrNull() }?.takeIf { it.isNotBlank() }?.let { LyricsParser.parse(it, p.name) } }
            }.mapNotNull { it.await() }
        }

    fun choose(t: Track, l: Lyrics) {
        File(cacheDir, hash(t.id) + ".txt").writeText(l.provider + "\n" + l.raw)
    }

    companion object {
        const val OWN = "Eigene Version"
    }
}
