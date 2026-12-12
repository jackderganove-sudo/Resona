/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.autoeq

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * AutoEq profiles (round 16): ~6000 models bundled (assets/autoeq/profiles.txt, built by
 * scripts/autoeq_bundle.py, one profile per model), plus an optional online lookup in
 * AutoEq's full index for models that are newer than the bundle or other sources.
 */
object AutoEqLibrary {
    private const val TAG = "ResonaAutoEq"
    private const val RAW = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"

    data class OnlineEntry(val name: String, val source: String, val path: String)

    @Volatile
    private var bundled: List<AutoEqProfile>? = null
    private val mutex = Mutex()
    private var onlineIndex: List<OnlineEntry>? = null

    suspend fun profiles(context: Context): List<AutoEqProfile> =
        bundled ?: withContext(Dispatchers.IO) {
            mutex.withLock {
                bundled ?: runCatching {
                    context.assets.open("autoeq/profiles.txt").bufferedReader().useLines { lines ->
                        lines.mapNotNull(AutoEqProfile::parseLine).toList()
                    }
                }.onFailure { Log.w(TAG, "bundle not readable", it) }.getOrDefault(emptyList()).also { bundled = it }
            }
        }

    /** Best bundled model for an output name, or null. */
    suspend fun match(context: Context, deviceName: String): AutoEqProfile? =
        AutoEqMatcher.best(deviceName, profiles(context), { it.name }, limit = 1).firstOrNull()?.first

    suspend fun search(context: Context, query: String): List<AutoEqProfile> =
        AutoEqMatcher.search(query, profiles(context), { it.name })

    /** AutoEq's full index (all sources), loaded once on demand (~850 KB). */
    suspend fun searchOnline(query: String): List<OnlineEntry> {
        val index = onlineIndex ?: withContext(Dispatchers.IO) {
            val text = get(RAW + "INDEX.md") ?: return@withContext null
            parseIndex(text).also { onlineIndex = it }
        } ?: return emptyList()
        return AutoEqMatcher.search(query, index, { it.name })
    }

    suspend fun fetch(entry: OnlineEntry): AutoEqProfile? =
        withContext(Dispatchers.IO) {
            val folder = entry.path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val file = URLEncoder.encode("${entry.name} ParametricEQ.txt", "UTF-8").replace("+", "%20")
            get("$RAW$folder/$file")?.let { AutoEqProfile.parseParametricEqText(entry.name, entry.source, it) }
        }

    /** `- [Name](./source/rig/Name) by source on rig` lines of INDEX.md. */
    fun parseIndex(text: String): List<OnlineEntry> {
        val line = Regex("""^- \[(.+?)]\(\./(.+?)\) by (.+?)(?: on .*)?$""")
        return text.lineSequence().mapNotNull { l ->
            val m = line.find(l.trim()) ?: return@mapNotNull null
            val path = URLDecoder.decode(m.groupValues[2].replace("+", "%2B"), "UTF-8")
            OnlineEntry(m.groupValues[1], m.groupValues[3], path)
        }.toList()
    }

    private fun get(url: String): String? =
        runCatching {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            try {
                if (connection.responseCode != 200) null else connection.inputStream.bufferedReader().readText()
            } finally {
                connection.disconnect()
            }
        }.onFailure { Log.w(TAG, "fetch failed (${it.javaClass.simpleName})") }.getOrNull()
}
