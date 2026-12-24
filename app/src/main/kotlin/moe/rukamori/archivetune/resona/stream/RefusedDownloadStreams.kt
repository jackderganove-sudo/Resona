/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.stream

import java.util.concurrent.ConcurrentHashMap

/**
 * What a download does after YouTube refused its stream link (23.12.2026). Downloads kept
 * the refused link in the resolver's cache or got the next one from the same client until
 * the download failed (Pixel, signed out: 67 and 44 tries, never another client).
 *
 * - Always forget the refused link, so the next attempt gets a new one.
 * - Link from the youtubei runtime, signed out: block the runtime for this song at once.
 *   It would answer with the same client again; the app's own clients take over.
 * - Runtime signed in, or one of the app's own clients: the first refusal can be the
 *   token's or session's fault, so one more try; the second refusal blocks it for this song.
 */
class RefusedDownloadStreams(
    private val forgetLinks: (mediaId: String) -> Unit,
    private val blockClient: (mediaId: String, clientKey: String, httpStatus: Int) -> Unit,
) {
    private val refusedOnce = ConcurrentHashMap<String, MutableSet<String>>()

    /** True when the next attempt needs fresh session tokens (runtime, signed in). */
    fun onRefused(
        mediaId: String,
        clientKey: String,
        httpStatus: Int,
        linkExpired: Boolean,
        fromRuntime: Boolean,
        signedIn: Boolean,
    ): Boolean {
        forgetLinks(mediaId)
        val key = if (fromRuntime) StreamFallback.RUNTIME_KEY else clientKey
        // An expired link says nothing about the client.
        if (linkExpired || key.isEmpty()) return false
        val runtimeWithLogin = fromRuntime && signedIn
        val firstRefusal = refusedOnce.getOrPut(mediaId) { ConcurrentHashMap.newKeySet() }.add(key)
        if (!firstRefusal || fromRuntime && !signedIn) blockClient(mediaId, key, httpStatus)
        return runtimeWithLogin && httpStatus == 403
    }

    /** The download completed, failed for good or was removed. */
    fun onFinished(mediaId: String) {
        refusedOnce.remove(mediaId)
    }

    companion object {
        /** 416 is not among them: the chunked reader sees it at the end of a song. */
        val REFUSAL_CODES = setOf(403, 404, 410)
    }
}
