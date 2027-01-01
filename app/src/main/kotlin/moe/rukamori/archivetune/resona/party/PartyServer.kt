/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.party

import dev.jackderganove.resona.sync.SyncNet
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom

@Serializable
data class PageSong(
    val id: String,
    val title: String,
    val artist: String,
    val cover: String? = null,
    val seconds: Int? = null,
)

@Serializable
data class PageWish(
    val id: Long,
    val song: PageSong,
    val name: String,
    val state: String,
    val before: Int? = null,
    val mine: Boolean,
)

@Serializable
data class PageState(
    val now: PageSong? = null,
    val playing: Boolean = false,
    /** The host says yes or no to every wish. */
    val ask: Boolean = false,
    val limit: Int = 0,
    val wishes: List<PageWish> = emptyList(),
)

@Serializable
data class PageSongs(val songs: List<PageSong>)

@Serializable
data class PageAnswer(val answer: String)

@Serializable
private data class WishRequest(
    val guest: String,
    val name: String = "",
    val song: String,
)

@Serializable
private data class TakeBackRequest(
    val guest: String,
    val wish: Long,
)

/** What the page can ask the phone. [guest] is a random id the guest's browser made up. */
interface PartyBackend {
    fun state(guest: String): PageState

    /** Null when the search failed. */
    suspend fun search(query: String): List<PageSong>?

    suspend fun wish(
        guest: String,
        name: String,
        songId: String,
    ): WishAnswer

    suspend fun takeBack(
        guest: String,
        wish: Long,
    ): Boolean
}

/**
 * The page for the guests, served by the phone itself. Everything is below a random [token] that is
 * only in the QR code, and only devices of the same network are answered.
 */
class PartyServer(
    private val page: ByteArray,
    private val backend: PartyBackend,
    val token: String = newToken(),
) {
    private var engine: EmbeddedServer<*, *>? = null
    private val searches = PartyRateLimit(max = 40, windowMs = 60_000)
    private val changes = PartyRateLimit(max = 30, windowMs = 60_000)

    /** Starts on [preferredPort], or on any free port when that one is taken. Returns the port. */
    suspend fun start(preferredPort: Int = DEFAULT_PORT): Int {
        check(engine == null)
        val port = if (isFree(preferredPort)) preferredPort else 0
        val server =
            embeddedServer(CIO, port = port, host = "0.0.0.0") {
                intercept(ApplicationCallPipeline.Plugins) {
                    call.response.header("Cache-Control", "no-store")
                    call.response.header("X-Content-Type-Options", "nosniff")
                    // Covers come from other servers, which must not learn the address of the party.
                    call.response.header("Referrer-Policy", "no-referrer")
                    if (!SyncNet.isLocal(call.request.local.remoteAddress)) {
                        call.respondText("", status = HttpStatusCode.Forbidden)
                        finish()
                    }
                }
                routing {
                    route("/$token") {
                        get {
                            call.response.header("Content-Security-Policy", CONTENT_POLICY)
                            call.respondBytes(page, ContentType.Text.Html.withParameter("charset", "utf-8"))
                        }
                        get("/state") {
                            call.json(PageState.serializer(), backend.state(call.guest() ?: return@get call.bad()))
                        }
                        get("/search") {
                            val query = call.request.queryParameters["q"].orEmpty().trim().take(MAX_QUERY)
                            if (query.isEmpty()) return@get call.bad()
                            if (!searches.allows(call.request.local.remoteAddress)) return@get call.tooFast()
                            val songs = backend.search(query)
                            if (songs == null) {
                                call.respondText("", status = HttpStatusCode.BadGateway)
                            } else {
                                call.json(PageSongs.serializer(), PageSongs(songs))
                            }
                        }
                        post("/wish") {
                            val request = call.body(WishRequest.serializer())
                            if (request == null || !isGuestId(request.guest)) return@post call.bad()
                            if (!changes.allows(call.request.local.remoteAddress)) return@post call.tooFast()
                            val answer = backend.wish(request.guest, request.name, request.song)
                            call.json(PageAnswer.serializer(), PageAnswer(answer.name))
                        }
                        post("/back") {
                            val request = call.body(TakeBackRequest.serializer())
                            if (request == null || !isGuestId(request.guest)) return@post call.bad()
                            if (!changes.allows(call.request.local.remoteAddress)) return@post call.tooFast()
                            val done = backend.takeBack(request.guest, request.wish)
                            call.json(PageAnswer.serializer(), PageAnswer(if (done) "DONE" else "TOO_LATE"))
                        }
                    }
                }
            }
        engine = server
        server.startSuspend(wait = false)
        return server.engine.resolvedConnectors().first().port
    }

    fun stop() {
        engine?.stop(gracePeriodMillis = 0, timeoutMillis = 500)
        engine = null
    }

    private fun ApplicationCall.guest(): String? = request.queryParameters["guest"]?.takeIf(::isGuestId)

    private suspend fun ApplicationCall.bad() = respondText("", status = HttpStatusCode.BadRequest)

    private suspend fun ApplicationCall.tooFast() = respondText("", status = HttpStatusCode.TooManyRequests)

    private suspend fun <T> ApplicationCall.json(
        serializer: KSerializer<T>,
        value: T,
    ) = respondText(json.encodeToString(serializer, value), ContentType.Application.Json)

    private suspend fun <T> ApplicationCall.body(serializer: KSerializer<T>): T? =
        try {
            // One byte more than allowed is enough to see that it is too long.
            val bytes = receiveChannel().readRemaining(MAX_BODY + 1L).readByteArray()
            if (bytes.size > MAX_BODY) null else json.decodeFromString(serializer, bytes.decodeToString())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    companion object {
        /** Next to the home network sync (47321). */
        const val DEFAULT_PORT = 47322
        private const val MAX_BODY = 4_096
        private const val MAX_QUERY = 100
        private const val TOKEN_LENGTH = 8

        /** Without letters and digits that look alike: a guest may have to type it. */
        private const val TOKEN_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"
        private const val CONTENT_POLICY =
            "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src https: data:; " +
                "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

        private val json = Json { ignoreUnknownKeys = true }
        private val guestId = Regex("[A-Za-z0-9]{8,40}")

        fun isGuestId(id: String) = guestId.matches(id)

        fun newToken(): String {
            val random = SecureRandom()
            return String(CharArray(TOKEN_LENGTH) { TOKEN_LETTERS[random.nextInt(TOKEN_LETTERS.length)] })
        }

        private fun isFree(port: Int): Boolean =
            try {
                ServerSocket().use {
                    it.reuseAddress = true
                    it.bind(InetSocketAddress(port))
                }
                true
            } catch (_: IOException) {
                false
            }
    }
}
