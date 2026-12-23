/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.stream

import java.util.concurrent.ConcurrentHashMap

/**
 * What a download does after YouTube refused its stream link (23.12.2026). The player
 * already switched clients then; downloads kept the refused link in the resolver's cache
 * and asked for the same link on every retry until the download failed.
 *
 * - Always forget the refused link, so the next attempt gets a new one.
 * - First refusal of a client for a song: the same client may try once more with a fresh
 *   session (the refusal can be the session's fault).
 * - Second refusal: block that client for this song, the next client takes over.
 */
class RefusedDownloadStreams(
    private val forgetLinks: (mediaId: String) -> Unit,
    private val blockClient: (mediaId: String, clientKey: String, httpStatus: Int) -> Unit,
) {
    private val refusedOnce = ConcurrentHashMap<String, MutableSet<String>>()

    fun onRefused(
        mediaId: String,
        clientKey: String,
        httpStatus: Int,
        linkExpired: Boolean,
    ) {
        forgetLinks(mediaId)
        // An expired link says nothing about the client.
        if (linkExpired || clientKey.isEmpty()) return
        val clients = refusedOnce.getOrPut(mediaId) { ConcurrentHashMap.newKeySet() }
        if (!clients.add(clientKey)) blockClient(mediaId, clientKey, httpStatus)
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
