package moe.rukamori.archivetune.sources.mixcloud

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.HttpGet
import moe.rukamori.archivetune.sources.HttpResponse
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.MixSection
import moe.rukamori.archivetune.sources.ResponseCache
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.StreamProtocol
import moe.rukamori.archivetune.sources.indexAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Fixtures: real answers recorded in CI on 13.12.2026, shortened; stream URLs replaced by fakes. */
class MixcloudParserTest {
    private fun fixture(name: String) =
        javaClass.getResource("/mixcloud/$name")!!.readText()

    @Test
    fun searchCloudcasts() {
        val page = MixcloudParser.parseList(fixture("search.json"), offset = 0)
        assertEquals(2, page.items.size)
        val first = page.items[0]
        assertEquals(ItemKind.MIX, first.kind)
        assertEquals("/DJJazzyJeff/dj-jazzy-jeff-boiler-room/", first.key)
        assertEquals("DJ Jazzy Jeff - Boiler Room", first.title)
        assertEquals("DJ Jazzy Jeff", first.subtitle)
        assertEquals("/DJJazzyJeff/", first.ownerKey)
        assertTrue(first.artworkUrl!!.contains("1024x1024"))
        assertTrue(first.tags.contains("Boiler Room"))
        assertFalse(first.capabilities.canDownload)
        assertFalse(first.capabilities.hasLyrics)
        assertEquals(2, page.nextOffset)
    }

    @Test
    fun tagListAndUserMixes() {
        assertTrue(MixcloudParser.parseList(fixture("tag.json"), 0).items.all { it.kind == ItemKind.MIX })
        val mixes = MixcloudParser.parseList(fixture("cloudcasts.json"), 0)
        assertTrue(mixes.items.isNotEmpty())
        assertTrue(mixes.items.all { it.ownerKey == "/spartacus/" })
    }

    @Test
    fun userProfile() {
        val u = MixcloudParser.parseObject(fixture("user.json"))
        assertEquals(ItemKind.ARTIST, u.kind)
        assertEquals("Spartacus", u.title)
        assertEquals("London, United Kingdom", u.subtitle)
    }

    @Test
    fun cloudcastRest() {
        val c = MixcloudParser.parseObject(fixture("cloudcast.json"))
        assertEquals(ItemKind.MIX, c.kind)
        assertEquals("Party Time", c.title)
        assertEquals(3361, c.durationSeconds)
    }

    @Test
    fun graphQlCloudcastWithSectionsAndStreams() {
        val c = MixcloudParser.parseGraphQlCloudcast(fixture("graphql_cloudcast.json"), "/spartacus/party-time/")
        assertEquals("Party Time", c.item.title)
        assertEquals("Spartacus", c.item.subtitle)
        assertEquals(3361, c.item.durationSeconds)
        assertEquals(9, c.item.sections.size)
        assertEquals(MixSection(0, "Jazztronik", "Samurai (12\" Mix)"), c.item.sections[0])
        assertEquals(416, c.item.sections[1].startSeconds)
        assertEquals(listOf(StreamProtocol.HLS, StreamProtocol.HTTP, StreamProtocol.DASH), c.formats.map { it.protocol })
        assertEquals("https://aod.mixcloud.com/secure/hls/test/example.m4a/index.m3u8", c.formats[0].url)
        assertEquals("https://dl.mixcloud.com/secure/c/m4a/64/test/example.m4a?sig=TEST", c.formats[1].url)
        assertNull(MixcloudParser.failureFor(c))
    }

    @Test
    fun restrictedAndNotFound() {
        val c = MixcloudParser.parseGraphQlCloudcast(fixture("graphql_restricted.json"), "/a/x/")
        assertEquals(FailureReason.REPEAT_PLAY_LIMIT, MixcloudParser.failureFor(c)!!.reason)
        try {
            MixcloudParser.parseGraphQlCloudcast(fixture("graphql_notfound.json"), "/a/x/")
            fail()
        } catch (e: SourceException) {
            assertEquals(FailureReason.NOT_FOUND, e.reason)
        }
    }

    @Test
    fun currentSection() {
        val s = MixcloudParser.parseGraphQlCloudcast(fixture("graphql_cloudcast.json"), "/s/p/").item.sections
        assertEquals(0, s.indexAt(10.0))
        assertEquals(1, s.indexAt(416.0))
        assertEquals(1, s.indexAt(715.9))
        assertEquals(8, s.indexAt(9999.0))
        assertEquals(-1, emptyList<MixSection>().indexAt(5.0))
    }

    @Test
    fun keys() {
        assertEquals("dj" to "nonstop nhạc", MixcloudParser.splitKey("/dj/nonstop%20nh%E1%BA%A1c/"))
        assertEquals("/dj/mix/", MixcloudSource.normalizeKey("https://www.mixcloud.com/dj/mix/?utm=1"))
        assertEquals("/dj/mix/", MixcloudSource.normalizeKey("dj/mix"))
    }

    @Test
    fun rateLimitBacksOffAndCaches() = runBlocking {
        var calls = 0
        var now = 0L
        val http = HttpGet { _, _ ->
            calls++
            if (calls == 1) HttpResponse(200, fixture("search.json"), emptyMap())
            else HttpResponse(403, """{"error":{"type":"RateLimitException","retry_after":30}}""", mapOf("Retry-After" to "30"))
        }
        val src = MixcloudSource(http, ResponseCache { now })
        src.search("boiler room", ItemKind.MIX)
        src.search("boiler room", ItemKind.MIX) // cached
        assertEquals(1, calls)
        try { src.search("other", ItemKind.MIX); fail() } catch (e: SourceException) {
            assertEquals(FailureReason.RATE_LIMITED, e.reason); assertEquals(30L, e.retryAfterSeconds)
        }
        try { src.search("third", ItemKind.MIX); fail() } catch (e: SourceException) {
            assertEquals(FailureReason.RATE_LIMITED, e.reason)
        }
        assertEquals(2, calls) // no request during back-off
        now += 31_000
        try { src.search("fourth", ItemKind.MIX) } catch (_: SourceException) {}
        assertEquals(3, calls)
    }

    @Test
    fun resolveStreamUsesFreshEntryNotDetailsCache() = runBlocking {
        var calls = 0
        val http = HttpGet { url, _ ->
            calls++
            assertTrue(url.startsWith(MixcloudSource.GRAPHQL))
            HttpResponse(200, fixture("graphql_cloudcast.json"), emptyMap())
        }
        val src = MixcloudSource(http)
        src.details("/spartacus/party-time/")
        val s = src.resolveStream("https://www.mixcloud.com/spartacus/party-time/")
        assertEquals(2, calls)
        assertEquals(5L * 1024 * 1024, s.chunkSizeBytes)
        assertTrue(s.headers["User-Agent"]!!.contains("Mozilla"))
    }
}
