package moe.rukamori.archivetune.resona

import moe.rukamori.archivetune.resona.stream.StreamFallback
import moe.rukamori.archivetune.utils.potoken.BrokenWebViewException
import moe.rukamori.archivetune.utils.potoken.PoTokenException
import moe.rukamori.archivetune.utils.potoken.tokenEngineNetworkFailure
import org.junit.Assert.assertFalse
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
}
