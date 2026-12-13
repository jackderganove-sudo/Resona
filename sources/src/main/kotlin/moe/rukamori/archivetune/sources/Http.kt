package moe.rukamori.archivetune.sources

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class HttpResponse(val code: Int, val body: String, val headers: Map<String, String>) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
}

/** Small seam so parsers and sources can be tested without network. */
fun interface HttpGet {
    suspend fun get(url: String, headers: Map<String, String>): HttpResponse
}

class OkHttpGet(private val client: OkHttpClient = defaultClient) : HttpGet {
    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
            try {
                client.newCall(req).execute().use { r ->
                    HttpResponse(r.code, r.body.string(), r.headers.toMultimap().mapValues { it.value.firstOrNull().orEmpty() })
                }
            } catch (e: IOException) {
                throw SourceException(FailureReason.NETWORK, e.message ?: "network error", cause = e)
            }
        }

    companion object {
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }
    }
}

/** Mobile browser UA: each request looks like normal playback from a browser. */
const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0 Mobile Safari/537.36"

/** In-memory response cache with per-entry lifetime, plus a global back-off after rate limits. */
class ResponseCache(private val now: () -> Long = System::currentTimeMillis) {
    private data class Entry(val value: String, val expiresAt: Long)
    private val map = ConcurrentHashMap<String, Entry>()

    @Volatile
    var blockedUntil: Long = 0
        private set

    fun get(key: String): String? {
        val e = map[key] ?: return null
        if (e.expiresAt < now()) { map.remove(key); return null }
        return e.value
    }

    fun put(key: String, value: String, ttlMillis: Long) {
        if (map.size > 300) map.entries.filter { it.value.expiresAt < now() }.forEach { map.remove(it.key) }
        map[key] = Entry(value, now() + ttlMillis)
    }

    fun backOff(seconds: Long) { blockedUntil = now() + seconds * 1000 }

    fun remainingBackOffSeconds(): Long = ((blockedUntil - now()) / 1000).coerceAtLeast(0)
}
