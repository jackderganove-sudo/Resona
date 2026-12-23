package moe.rukamori.archivetune.resona

import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind
import moe.rukamori.archivetune.resona.stream.StreamFallback
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.potoken.BrokenWebViewException
import moe.rukamori.archivetune.utils.potoken.PoTokenException
import moe.rukamori.archivetune.utils.potoken.tokenEngineNetworkFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException

class StreamFallbackTest {
    @Test
    fun tokenEngineFailureFallsBackEvenWhenLoggedIn() {
        val redirectLoop = PoTokenException("BotGuard request was redirected more than 5 times")
        assertTrue(StreamFallback.shouldTryNativeClients(redirectLoop, hasLogin = true, youtubeiWantsAnotherClient = false))
        assertTrue(StreamFallback.shouldTryNativeClients(PoTokenException("BotGuard HTTP 500"), hasLogin = false, youtubeiWantsAnotherClient = false))
        assertTrue(StreamFallback.shouldTryNativeClients(BrokenWebViewException("no WebView"), hasLogin = true, youtubeiWantsAnotherClient = false))
    }

    @Test
    fun wrappedTokenFailureIsFound() {
        val wrapped = IOException("source error", IllegalStateException("resolve", PoTokenException("BotGuard HTTP 500")))
        assertTrue(StreamFallback.isTokenEngineFailure(wrapped))
        val suppressed = IOException("other").apply { addSuppressed(PoTokenException("x")) }
        assertTrue(StreamFallback.isTokenEngineFailure(suppressed))
    }

    @Test
    fun tokenTimeoutCountsButOtherTimeoutsDoNot() {
        assertTrue(StreamFallback.isTokenEngineFailure(SocketTimeoutException("Playback token generation timed out after 8000ms")))
        assertTrue(StreamFallback.isTokenEngineFailure(SocketTimeoutException("Timed out waiting for the playback token engine")))
        assertFalse(StreamFallback.isTokenEngineFailure(SocketTimeoutException("connect timed out")))
    }

    @Test
    fun otherFailuresKeepTheOldRule() {
        val other = IOException("HTTP 403")
        assertFalse(StreamFallback.shouldTryNativeClients(other, hasLogin = true, youtubeiWantsAnotherClient = true))
        assertTrue(StreamFallback.shouldTryNativeClients(other, hasLogin = false, youtubeiWantsAnotherClient = true))
        assertFalse(StreamFallback.shouldTryNativeClients(other, hasLogin = false, youtubeiWantsAnotherClient = false))
    }

    @Test
    fun tokenEngineNetworkErrorFallsBackWhenLoggedIn() {
        // Pixel 12.12.: BotGuard hosts unreachable → "Connection reset" inside the token engine.
        val failure = tokenEngineNetworkFailure(SocketException("Connection reset"))
        assertTrue(StreamFallback.shouldTryNativeClients(failure, hasLogin = true, youtubeiWantsAnotherClient = false))
        // A bare connection reset elsewhere (e.g. the media download) keeps the old rule.
        assertFalse(StreamFallback.shouldTryNativeClients(SocketException("Connection reset"), hasLogin = true, youtubeiWantsAnotherClient = false))
    }

    @Test
    fun wrappedYoutubeiRefusalTriesTheOtherClients() {
        // 15.12.2026, Zuckowski songs: the repository wraps the youtubei failure, so the
        // old "is it a YoutubeiException" check never matched and nothing else was tried.
        val noFormat =
            YTPlayerUtils.BadStreamPlayerResponseException(
                videoId = "FZPOX_prrGg",
                failedClients = setOf("WEB_CREATOR"),
                cause = YoutubeiException(YoutubeiFailureKind.NO_FORMAT, "No direct audio format"),
            )
        assertEquals(YoutubeiFailureKind.NO_FORMAT, StreamFallback.youtubeiRefusal(noFormat))
        assertTrue(StreamFallback.shouldTryNativeClients(noFormat, hasLogin = true, youtubeiWantsAnotherClient = false))
        assertTrue(StreamFallback.shouldTryNativeClients(noFormat, hasLogin = false, youtubeiWantsAnotherClient = false))

        val botCheck =
            YTPlayerUtils.BotDetectionPlaybackException(
                videoId = "P2Ys9VRDI28",
                clients = setOf("MWEB"),
                cause = YoutubeiException(YoutubeiFailureKind.PO_TOKEN, "could not mint a token"),
            )
        assertTrue(StreamFallback.shouldTryNativeClients(botCheck, hasLogin = true, youtubeiWantsAnotherClient = false))

        val unavailable = YoutubeiException(YoutubeiFailureKind.UNAVAILABLE, "Dieses Video ist nicht verfügbar")
        assertTrue(StreamFallback.shouldTryNativeClients(unavailable, hasLogin = true, youtubeiWantsAnotherClient = false))
    }

    @Test
    fun networkFailuresAreNotAClientRefusal() {
        assertNull(StreamFallback.youtubeiRefusal(YoutubeiException(YoutubeiFailureKind.NETWORK, "offline")))
        assertNull(StreamFallback.youtubeiRefusal(IOException("HTTP 403")))
        assertFalse(
            StreamFallback.shouldTryNativeClients(
                YoutubeiException(YoutubeiFailureKind.TIMEOUT, "timed out"),
                hasLogin = true,
                youtubeiWantsAnotherClient = false,
            ),
        )
    }

    @Test
    fun onlyTheSignedOutRuntimeIsLeftAfterOneRefusal() {
        fun leaves(runtime: Boolean, token: Boolean, expired: Boolean) = StreamFallback.runtimeWouldRepeatRefusal(runtime, token, expired)
        assertTrue(leaves(runtime = true, token = false, expired = false))
        assertFalse(leaves(runtime = true, token = true, expired = false))
        assertFalse(leaves(runtime = false, token = false, expired = false))
        assertFalse(leaves(runtime = true, token = false, expired = true))
    }
}
