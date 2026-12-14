package dev.jackderganove.resona.desktop.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Line-by-line lyrics translation through the same Google endpoint as the Android app. */
object Translator {
    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()
    private val cache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** Translates [lines] to [target] (e.g. "de"); keeps the line count. */
    fun translate(lines: List<String>, target: String): List<String>? {
        val key = target + "\u0000" + lines.joinToString("\n")
        cache[key]?.let { return it }
        val out = ArrayList<String>()
        // Small batches keep the URL short and the line mapping exact.
        for (chunk in lines.chunked(25)) {
            val q = chunk.joinToString("\n") { it.ifBlank { "·" } }
            val url = "$ENDPOINT?client=gtx&sl=auto&tl=$target&dt=t&q=" + URLEncoder.encode(q, "UTF-8")
            val res = runCatching { client.send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(12)).GET().build(), HttpResponse.BodyHandlers.ofString()) }.getOrNull() ?: return null
            if (res.statusCode() != 200) return null
            val text = parse(res.body()) ?: return null
            val parts = text.split('\n')
            for (i in chunk.indices) out += parts.getOrNull(i)?.trim()?.takeIf { it != "·" }.orEmpty()
        }
        cache[key] = out
        return out
    }

    fun parse(body: String): String? =
        runCatching {
            val arr = Json.parseToJsonElement(body).jsonArray[0] as JsonArray
            arr.joinToString("") { it.jsonArray[0].jsonPrimitive.content }
        }.getOrNull()
}
