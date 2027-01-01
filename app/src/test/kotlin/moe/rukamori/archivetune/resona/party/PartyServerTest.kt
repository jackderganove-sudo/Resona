package moe.rukamori.archivetune.resona.party

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** The real server and page on this computer, with a made up music library. */
class PartyServerTest {
    private val room = PartyRoom()
    private val backend =
        object : PartyBackend {
            override fun state(guest: String) =
                PageState(
                    now = PageSong("n", "Now <b>", "Artist"),
                    limit = room.limit,
                    wishes =
                        PartyRoom.sorted(room.all()).map {
                            PageWish(it.id, PageSong(it.song.id, it.song.title, it.song.artist), it.guestName, it.state.name, it.songsBefore, it.guestId == guest)
                        },
                )

            override suspend fun search(query: String): List<PageSong>? =
                if (query == "broken") null else listOf(PageSong("id1", "$query ä", "Artist", null, 125), PageSong("id2", "<img src=x onerror=alert(1)>", "Evil"))

            override suspend fun wish(
                guest: String,
                name: String,
                songId: String,
            ): WishAnswer {
                val song = PartySong(songId, "Title $songId", "Artist", null, null)
                room.refuses(guest, song)?.let { return it }
                val wish = room.add(guest, name, song)!!
                room.queued(wish.id, "e$songId")
                return WishAnswer.ADDED
            }

            override suspend fun takeBack(
                guest: String,
                wish: Long,
            ) = room.takeBack(wish, guest) != null
        }
    private val page = File("src/main/assets/party/index.html").readBytes()
    private val server = PartyServer(page, backend)
    private val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
    private var port = 0

    @Before
    fun start() {
        port = runBlocking { server.start(0) }
    }

    @After
    fun stop() = server.stop()

    private fun get(path: String) = send(HttpRequest.newBuilder(uri(path)).build())

    private fun post(
        path: String,
        body: String,
    ) = send(HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.ofString(body)).build())

    private fun uri(path: String) = URI("http://127.0.0.1:$port$path")

    private fun send(request: HttpRequest): HttpResponse<String> = client.send(request, HttpResponse.BodyHandlers.ofString())

    private val root get() = "/${server.token}"

    @Test
    fun servesThePageOnlyBelowTheToken() {
        val answer = get(root)
        assertEquals(200, answer.statusCode())
        assertEquals(page.decodeToString(), answer.body())
        assertEquals("no-referrer", answer.headers().firstValue("Referrer-Policy").get())
        assertTrue(answer.headers().firstValue("Content-Security-Policy").get().startsWith("default-src 'none'"))
        assertEquals(404, get("/").statusCode())
        assertEquals(404, get("/state?guest=aaaaaaaaaa").statusCode())
        assertEquals(404, get("/wrongtok/state?guest=aaaaaaaaaa").statusCode())
    }

    @Test
    fun wishAndTakeBack() {
        val wish = """{"guest":"aaaaaaaaaa","name":"Anna","song":"id1"}"""
        assertEquals("""{"answer":"ADDED"}""", post("$root/wish", wish).body())
        assertEquals("""{"answer":"ALREADY_WISHED"}""", post("$root/wish", wish).body())
        assertTrue(get("$root/state?guest=aaaaaaaaaa").body().contains(""""mine":true"""))
        val other = get("$root/state?guest=bbbbbbbbbb").body()
        assertTrue(other.contains(""""mine":false"""))
        assertTrue("ids of other guests stay secret", !other.contains("aaaaaaaaaa"))
        assertEquals("""{"answer":"TOO_LATE"}""", post("$root/back", """{"guest":"bbbbbbbbbb","wish":1}""").body())
        assertEquals("""{"answer":"DONE"}""", post("$root/back", """{"guest":"aaaaaaaaaa","wish":1}""").body())
    }

    @Test
    fun search() {
        assertTrue(get("$root/search?q=H%C3%A4nde%20hoch").body().contains("Hände hoch ä"))
        assertEquals(400, get("$root/search?q=").statusCode())
        assertEquals(502, get("$root/search?q=broken").statusCode())
        val codes = (1..50).map { get("$root/search?q=x").statusCode() }
        assertTrue(429 in codes)
    }

    @Test
    fun refusesBrokenAndHugeBodies() {
        assertEquals(400, post("$root/wish", "nope").statusCode())
        assertEquals(400, post("$root/wish", """{"guest":"../x","song":"id1"}""").statusCode())
        assertEquals(400, post("$root/wish", """{"guest":"aaaaaaaaaa","song":"${"x".repeat(100_000)}"}""").statusCode())
        assertEquals(400, get("$root/state").statusCode())
    }

    @Test
    fun takesAnotherPortWhenItsOwnIsBusy() {
        ServerSocket().use { busy ->
            busy.bind(InetSocketAddress(0))
            val second = PartyServer(page, backend)
            val other = runBlocking { second.start(busy.localPort) }
            assertNotEquals(busy.localPort, other)
            assertNotEquals(server.token, second.token)
            second.stop()
        }
    }
}
