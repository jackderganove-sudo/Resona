package moe.rukamori.archivetune.resona.stream

import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind
import moe.rukamori.archivetune.utils.potoken.BrokenWebViewException
import moe.rukamori.archivetune.utils.potoken.PoTokenException

/**
 * Resona: when may the stream resolver switch to the app's own multi-client resolver
 * (iOS first, clients that return direct URLs without a BotGuard token)?
 *
 * - Before: only without a login and only for some youtubei failures. A failing token
 *   engine (BotGuard redirect loop, "BotGuard HTTP 500", WebView broken, token timeout)
 *   ended in "No stream available" – logged in it hit every song that was not
 *   downloaded, now and then (Pixel, 08.12.2026).
 * - Now: a token-engine failure always tries the other clients (with or without
 *   login); everything else keeps the old rule.
 * - 15.12.2026 (Zuckowski songs on a Samsung, iPad too, OpenTune played them): the
 *   youtubei repository wraps its failures (NO_FORMAT → BadStreamPlayerResponseException,
 *   PO_TOKEN → BotDetectionPlaybackException), so the old check "is it a YoutubeiException"
 *   never matched and the other clients were never asked. The kind is now read from the
 *   cause chain, and a YouTube refusal of the youtubei client (no format, sign-in or bot
 *   check, "video unavailable" for that client) always tries the other clients, logged in
 *   or not: a song that plays through another client beats an error dialog.
 */
object StreamFallback {
    fun shouldTryNativeClients(
        failure: Throwable,
        hasLogin: Boolean,
        youtubeiWantsAnotherClient: Boolean,
    ): Boolean {
        if (isTokenEngineFailure(failure)) return true
        if (youtubeiRefusal(failure) != null) return true
        return !hasLogin && youtubeiWantsAnotherClient
    }

    /** Key of the whole youtubei runtime in YTPlayerUtils' list of refused clients (per song). */
    const val RUNTIME_KEY = "YOUTUBEI_RUNTIME"

    /**
     * A refused link of the runtime without a verified token comes from its signed-out client
     * (visionOS): asking again returns the same kind of link. With a token (signed in) the
     * runtime gets fresh tokens and its own retry instead.
     */
    fun runtimeWouldRepeatRefusal(
        fromRuntime: Boolean,
        hasVerifiedToken: Boolean,
        linkExpired: Boolean,
    ): Boolean = fromRuntime && !hasVerifiedToken && !linkExpired

    /** Kinds where another YouTube client may well get the song (each client is judged on its own). */
    val CLIENT_REFUSAL_KINDS =
        setOf(
            YoutubeiFailureKind.NO_FORMAT,
            YoutubeiFailureKind.LOGIN_REQUIRED,
            YoutubeiFailureKind.PO_TOKEN,
            YoutubeiFailureKind.UNAVAILABLE,
            YoutubeiFailureKind.DECIPHER,
        )

    /** The youtubei refusal anywhere in the cause chain (it arrives wrapped), or null. */
    fun youtubeiRefusal(failure: Throwable): YoutubeiFailureKind? =
        causes(failure)
            .filterIsInstance<YoutubeiException>()
            .map { it.kind }
            .firstOrNull { it in CLIENT_REFUSAL_KINDS }

    fun isTokenEngineFailure(failure: Throwable): Boolean =
        causes(failure).any { cause ->
            cause is PoTokenException ||
                cause is BrokenWebViewException ||
                cause is java.net.SocketTimeoutException && cause.message.orEmpty().contains("token", ignoreCase = true)
        }

    private fun causes(failure: Throwable): Sequence<Throwable> =
        generateSequence(failure) { it.cause?.takeIf { next -> next !== it } }.take(16) +
            failure.suppressed.asSequence()
}
