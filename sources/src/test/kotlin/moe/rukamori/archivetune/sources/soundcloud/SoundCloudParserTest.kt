package moe.rukamori.archivetune.sources.soundcloud

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.HttpGet
import moe.rukamori.archivetune.sources.HttpResponse
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.MemoryKeyValueStore
import moe.rukamori.archivetune.sources.ResponseCache
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.StreamProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Fixtures: real api-v2 answers recorded in CI on 13.12.2026 (scripts/sources/probe.py),
 * client_id and stream URL replaced by fakes. track_snipped / track_blocked are the real
 * track with policy SNIP / BLOCK set by hand (no Go+ track turned up in the probe).
 */
class SoundCloudParserTest {
    private fun fixture(name: String) = javaClass.getResource("/soundcloud/$name")!!.readText()

    @Test
    fun clientIdFromPageAndBundle() {
        assertEquals("AbCdEfGhIjKlMnOpQrStUvWxYz012345", SoundCloudParser.clientIdFromHtml(fixture("home.html")))
        assertNull(SoundCloudParser.clientIdFromHtml(fixture("old_home.html")))
        assertEquals("https://a-v2.sndcdn.com/assets/49-test.js", SoundCloudParser.scriptUrls(fixture("old_home.html")).first())
        assertEquals("ZyXwVuTsRqPoNmLkJiHgFeDcBa987654", SoundCloudParser.clientIdFromScript(fixture("bundle.js")))
    }

    @Test
    fun searchTracks() {
        val page = SoundCloudParser.parseCollection(fixture("search_tracks.json"), offset = 0, limit = 3)
        assertEquals(3, page.items.size)
        val first = page.items[0]
        assertEquals(ItemKind.TRACK, first.kind)
        assertEquals("80109519", first.key)
        assertTrue(first.title.startsWith("DJ Pulse"))
        assertNotNull(first.subtitle)
        assertNotNull(first.ownerKey)
        assertTrue(first.webUrl!!.startsWith("https://soundcloud.com/"))
        assertEquals(3, page.nextOffset)
        // Not made downloadable by the artist, still offered (saved from the stream, Emil 13.12.).
        assertTrue(first.capabilities.canDownload)
    }

    @Test
    fun searchUsers() {
        val page = SoundCloudParser.parseCollection(fixture("search_users.json"), offset = 0, limit = 2)
        val forss = page.items[0]
        assertEquals(ItemKind.ARTIST, forss.kind)
        assertEquals("183", forss.key)
        assertEquals("Forss", forss.title)
        assertEquals("Eric Quidenus-Wahlforss", forss.subtitle)
        assertTrue(forss.artworkUrl!!.contains("t500x500"))
    }

    @Test
    fun trackDetails() {
        val t = SoundCloudParser.parseTrack(fixture("track.json"))
        val item = t.item
        assertEquals("293", item.key)
        assertEquals("Flickermood", item.title)
        assertEquals("Forss", item.subtitle)
        assertEquals("183", item.ownerKey)
        assertEquals(213, item.durationSeconds)
        assertEquals(listOf("Electronic", "downtempo"), item.tags)
        assertTrue(item.artworkUrl!!.endsWith("-t500x500.jpg"))
        assertEquals("https://soundcloud.com/forss/flickermood", item.webUrl)
        // Flickermood is free to download; normal length: lyrics like YouTube.
        assertTrue(item.capabilities.canDownload)
        assertTrue(item.capabilities.hasLyrics)
        assertFalse(item.capabilities.previewOnly)
        // abr_sq is skipped (yt-dlp), the two AAC HLS variants stay, 160k first.
        val ordered = SoundCloudParser.orderTranscodings(t.transcodings)
        assertEquals(listOf("aac_160k", "aac_96k"), ordered.map { it.preset })
        assertTrue(ordered.all { it.protocol == StreamProtocol.HLS })
        assertNull(SoundCloudParser.failureFor(t))
    }

    @Test
    fun previewAndBlockedTracks() {
        val snip = SoundCloudParser.parseTrack(fixture("track_snipped.json"))
        assertTrue(snip.item.capabilities.previewOnly)
        assertFalse(snip.item.capabilities.canDownload)
        assertTrue(snip.transcodings.all { it.isPreview })
        assertNull(SoundCloudParser.failureFor(snip))

        val blocked = SoundCloudParser.parseTrack(fixture("track_blocked.json"))
        assertEquals(FailureReason.GEO_BLOCKED, SoundCloudParser.failureFor(blocked)!!.reason)
    }

    @Test
    fun downloadableTrack() {
        val t = SoundCloudParser.parseTrack(fixture("track_downloadable.json"))
        assertTrue(t.downloadable)
        assertTrue(t.item.capabilities.canDownload)
    }

    @Test
    fun longSetsHaveNoLyrics() {
        val body = fixture("track.json").replace("\"full_duration\":213890", "\"full_duration\":3600000")
        val item = SoundCloudParser.parseTrack(body).item
        assertFalse(item.capabilities.hasLyrics)
        assertTrue(item.capabilities.isMix)
    }

    @Test
    fun playlistWithStubs() {
        val body = fixture("playlist.json")
        val info = SoundCloudParser.parseObject(body)
        assertEquals(ItemKind.ALBUM, info.kind)
        assertEquals("Soulhack", info.title)
        val (full, missing) = SoundCloudParser.playlistTracks(body)
        assertEquals(listOf("290", "291", "292", "293", "294"), full.map { it.key })
        assertEquals(listOf(295L, 296L, 297L, 298L, 299L, 300L), missing)
        assertEquals(11, SoundCloudParser.playlistOrder(body).size)
    }

    @Test
    fun streamUrl() {
        assertTrue(SoundCloudParser.streamUrl(fixture("stream.json")).endsWith("playlist.m3u8?expires=0&Signature=TEST"))
    }

    /** Fake network: counts requests, answers by URL. */
    private class FakeHttp(val answer: (String) -> HttpResponse) : HttpGet {
        val urls = mutableListOf<String>()
        override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
            urls += url
            return answer(url)
        }
    }

    @Test
    fun resolveStreamPicksAacAndRenewsExpiredClientId() = runBlocking {
        val store = MemoryKeyValueStore().apply { put(SoundCloudSource.STORE_KEY, "OLDOLDOLDOLDOLDOLDOLDOLDOLDOLD12") }
        val http = FakeHttp { url ->
            when {
                url == "https://soundcloud.com/" -> HttpResponse(200, fixture("home.html"), emptyMap())
                url.contains("client_id=OLD") -> HttpResponse(401, "{}", emptyMap())
                url.contains("/tracks/293?") -> HttpResponse(200, fixture("track.json"), emptyMap())
                url.contains("/stream/hls?") -> HttpResponse(200, fixture("stream.json"), emptyMap())
                else -> HttpResponse(404, "{}", emptyMap())
            }
        }
        val source = SoundCloudSource(http, ResponseCache(), store)
        val stream = source.resolveStream("soundcloud:293")
        assertEquals(1, stream.formats.size)
        assertEquals(StreamProtocol.HLS, stream.formats[0].protocol)
        assertEquals("AbCdEfGhIjKlMnOpQrStUvWxYz012345", store.get(SoundCloudSource.STORE_KEY))
        // One page fetch for the new client_id, retried once; aac_160k only (no prefetching of others).
        assertEquals(1, http.urls.count { it == "https://soundcloud.com/" })
        assertEquals(1, http.urls.count { it.contains("/stream/hls?") && it.contains("client_id=AbCd") })
        assertTrue(http.urls.any { it.contains("track_authorization=") })
    }

    @Test
    fun blockedTrackFailsWithGeoReason() = runBlocking {
        val http = FakeHttp { url ->
            if (url.contains("/tracks/293?")) HttpResponse(200, fixture("track_blocked.json"), emptyMap())
            else HttpResponse(200, fixture("home.html"), emptyMap())
        }
        val source = SoundCloudSource(http, ResponseCache(), MemoryKeyValueStore().apply { put(SoundCloudSource.STORE_KEY, "x".repeat(32)) })
        try {
            source.resolveStream("293")
            fail("expected failure")
        } catch (e: SourceException) {
            assertEquals(FailureReason.GEO_BLOCKED, e.reason)
        }
    }
}
