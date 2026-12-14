package dev.jackderganove.resona.sync

import kotlinx.serialization.encodeToString
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Encrypt/decrypt helpers shared by client and server. */
object SyncWire {
    inline fun <reified T> seal(key: ByteArray, device: String, path: String, value: T, time: Long = System.currentTimeMillis()): String {
        val plain = SyncProtocol.json.encodeToString(value).toByteArray()
        return SyncProtocol.json.encodeToString(SyncCrypto.seal(key, device, path, plain, time))
    }

    fun envelope(body: String): SyncEnvelope = SyncProtocol.json.decodeFromString(SyncEnvelope.serializer(), body)

    inline fun <reified T> open(key: ByteArray, path: String, env: SyncEnvelope): T =
        SyncProtocol.json.decodeFromString(String(SyncCrypto.open(key, path, env)))
}

class SyncException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind { UNREACHABLE, REJECTED, BAD_KEY, PROTOCOL }
}

/** Client transport over plain HTTP (the body is AES-GCM encrypted and authenticated). */
class SyncHttpClient(
    private val host: String,
    private val port: Int,
    private val key: ByteArray,
    private val deviceId: String,
    private val timeoutMs: Int = 15_000,
) {
    fun sync(request: SyncRequest): SyncResponse = post(SyncProtocol.PATH_SYNC, request)

    fun hello(info: DeviceInfo): DeviceInfo = post(SyncProtocol.PATH_HELLO, info)

    private inline fun <reified Req, reified Res> post(path: String, body: Req): Res {
        val url = URI("http", null, host, port, path, null, null).toURL()
        val conn =
            try {
                (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs * 4
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.UNREACHABLE, "connect", e)
            }
        try {
            try {
                conn.outputStream.use { it.write(SyncWire.seal(key, deviceId, path, body).toByteArray()) }
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.UNREACHABLE, "send", e)
            }
            val code =
                try {
                    conn.responseCode
                } catch (e: IOException) {
                    throw SyncException(SyncException.Kind.UNREACHABLE, "response", e)
                }
            when (code) {
                200 -> Unit
                401, 403 -> throw SyncException(SyncException.Kind.BAD_KEY, "hub rejected the key ($code)")
                else -> throw SyncException(SyncException.Kind.REJECTED, "hub answered $code")
            }
            val text = conn.inputStream.use { String(it.readBytes()) }
            val env = SyncWire.envelope(text)
            return try {
                SyncWire.open(key, path, env)
            } catch (e: Exception) {
                throw SyncException(SyncException.Kind.PROTOCOL, "response not readable", e)
            }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Server-side request check: known device, fresh time, unused nonce, valid GCM tag.
 * [keyFor] returns the shared key of a paired device (or the pending pairing key).
 */
class SyncGate(
    private val keyFor: (deviceId: String) -> ByteArray?,
) {
    private val seen = ConcurrentHashMap<String, Long>()

    sealed interface Check {
        data class Ok(val key: ByteArray, val plain: ByteArray, val device: String) : Check

        data class Denied(val status: Int, val reason: String) : Check
    }

    fun check(path: String, body: String, now: Long = System.currentTimeMillis()): Check {
        val env = runCatching { SyncWire.envelope(body) }.getOrNull() ?: return Check.Denied(400, "bad envelope")
        if (env.v != SyncProtocol.VERSION) return Check.Denied(400, "protocol ${env.v}")
        if (kotlin.math.abs(now - env.time) > SyncProtocol.MAX_SKEW_MS) return Check.Denied(403, "clock skew")
        val key = keyFor(env.device) ?: return Check.Denied(401, "unknown device")
        val plain = runCatching { SyncCrypto.open(key, path, env) }.getOrNull() ?: return Check.Denied(401, "bad key")
        seen.entries.removeIf { now - it.value > 2 * SyncProtocol.MAX_SKEW_MS }
        if (seen.putIfAbsent(env.device + "/" + env.nonce, now) != null) return Check.Denied(403, "replay")
        return Check.Ok(key, plain, env.device)
    }
}
