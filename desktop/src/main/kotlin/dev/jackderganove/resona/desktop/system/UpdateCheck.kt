package dev.jackderganove.resona.desktop.system

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Update hint like on Android: looks at the GitHub releases for a newer `desktop-v*` tag and
 * shows a dismissible banner with a link. Never downloads or installs anything by itself.
 */
object UpdateCheck {
    const val RELEASES_API = "https://api.github.com/repos/jackderganove-sudo/Resona/releases?per_page=30"

    data class Update(val version: String, val url: String, val notes: String)

    /** Compares dotted versions ("0.1.10" > "0.1.9"). */
    fun newer(candidate: String, current: String): Boolean {
        val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Picks the newest non-draft, non-prerelease `desktop-v*` release newer than [current]. */
    fun pick(json: String, current: String): Update? {
        val arr = Json.parseToJsonElement(json) as? JsonArray ?: return null
        return arr.mapNotNull { el ->
            val o = el.jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (!tag.startsWith("desktop-v")) return@mapNotNull null
            if (o["draft"]?.jsonPrimitive?.content == "true" || o["prerelease"]?.jsonPrimitive?.content == "true") return@mapNotNull null
            Update(tag.removePrefix("desktop-v"), o["html_url"]?.jsonPrimitive?.content ?: return@mapNotNull null, o["body"]?.jsonPrimitive?.content.orEmpty())
        }.filter { newer(it.version, current) }
            .maxWithOrNull { x, y -> if (newer(x.version, y.version)) 1 else if (x.version == y.version) 0 else -1 }
    }

    fun check(current: String): Update? {
        // NORMAL: a renamed repository answers the old address with a redirect (Java's default ignores it).
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build()
        val req =
            HttpRequest.newBuilder(URI(RELEASES_API))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Resona-Desktop/$current")
                .build()
        val res = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (res.statusCode() != 200) return null
        return pick(res.body(), current)
    }

    /** Opens [url] in the user's browser (xdg-open, macOS open; AWT Desktop is often missing on Wayland). */
    fun openInBrowser(url: String) {
        runCatching { ProcessBuilder(if (Platform.isMac) "open" else "xdg-open", url).start() }
            .onFailure { runCatching { java.awt.Desktop.getDesktop().browse(URI(url)) } }
    }
}
