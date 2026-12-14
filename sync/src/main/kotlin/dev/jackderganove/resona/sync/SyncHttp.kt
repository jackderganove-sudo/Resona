package dev.jackderganove.resona.sync

import kotlinx.serialization.encodeToString
import java.io.IOException
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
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

/**
 * Client transport over plain HTTP/1.1 on a socket (the body is AES-GCM encrypted and
 * authenticated). A raw socket instead of HttpURLConnection, because Android blocks cleartext
 * HttpURLConnection to LAN addresses app-wide and IP ranges cannot be allowed one by one.
 */
class SyncHttpClient(
    private val host: String,
    private val port: Int,
    private val key: ByteArray,
    private val deviceId: String,
    private val timeoutMs: Int = 15_000,
) : SyncNode.SyncClientApi {
    override fun sync(request: SyncRequest): SyncResponse = post(SyncProtocol.PATH_SYNC, request)

    override fun hello(info: DeviceInfo): DeviceInfo = post(SyncProtocol.PATH_HELLO, info)

    companion object {
        /** Public hub info (no key needed), for pairing by typed code. */
        fun info(host: String, port: Int, timeoutMs: Int = 10_000): DeviceInfo {
            val (code, text) = SyncSocketHttp.post(host, port, SyncProtocol.PATH_INFO, ByteArray(0), timeoutMs)
            if (code != 200) throw SyncException(SyncException.Kind.REJECTED, "hub answered $code")
            return try {
                SyncProtocol.json.decodeFromString(DeviceInfo.serializer(), text)
            } catch (e: Exception) {
                throw SyncException(SyncException.Kind.PROTOCOL, "info not readable", e)
            }
        }
    }

    private inline fun <reified Req, reified Res> post(path: String, body: Req): Res {
        val (code, text) = SyncSocketHttp.post(host, port, path, SyncWire.seal(key, deviceId, path, body).toByteArray(), timeoutMs)
        when (code) {
            200 -> Unit
            401, 403 -> throw SyncException(SyncException.Kind.BAD_KEY, "hub rejected the key ($code)")
            else -> throw SyncException(SyncException.Kind.REJECTED, "hub answered $code")
        }
        return try {
            SyncWire.open(key, path, SyncWire.envelope(text))
        } catch (e: Exception) {
            throw SyncException(SyncException.Kind.PROTOCOL, "response not readable", e)
        }
    }
}

/** Minimal HTTP/1.1 POST (Connection: close, Content-Length or read to end). */
object SyncSocketHttp {
    fun post(host: String, port: Int, path: String, body: ByteArray, timeoutMs: Int): Pair<Int, String> {
        val socket = Socket()
        try {
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.soTimeout = timeoutMs * 4
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.UNREACHABLE, "connect", e)
            }
            try {
                val hostHeader = if (host.contains(':')) "[$host]:$port" else "$host:$port"
                val head =
                    "POST $path HTTP/1.1\r\nHost: $hostHeader\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                val out = BufferedOutputStream(socket.getOutputStream())
                out.write(head.toByteArray(Charsets.US_ASCII))
                out.write(body)
                out.flush()
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.UNREACHABLE, "send", e)
            }
            try {
                val input = BufferedInputStream(socket.getInputStream())
                val status = readLine(input) ?: throw SyncException(SyncException.Kind.PROTOCOL, "no status line")
                val code =
                    status.split(' ').getOrNull(1)?.toIntOrNull()
                        ?: throw SyncException(SyncException.Kind.PROTOCOL, "bad status line")
                var length = -1
                var chunked = false
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val name = line.substringBefore(':').trim().lowercase()
                    val value = line.substringAfter(':', "").trim()
                    if (name == "content-length") length = value.toIntOrNull() ?: -1
                    if (name == "transfer-encoding" && value.lowercase().contains("chunked")) chunked = true
                }
                val bytes =
                    when {
                        chunked -> readChunked(input)
                        length >= 0 -> readExactly(input, length)
                        else -> input.readBytes()
                    }
                return code to String(bytes, Charsets.UTF_8)
            } catch (e: SyncException) {
                throw e
            } catch (e: IOException) {
                throw SyncException(SyncException.Kind.UNREACHABLE, "response", e)
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString(Charsets.US_ASCII.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 16_384) throw SyncException(SyncException.Kind.PROTOCOL, "header too long")
        }
        return buf.toString(Charsets.US_ASCII.name())
    }

    private fun readExactly(input: InputStream, n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(out, off, n - off)
            if (r == -1) throw IOException("short body")
            off += r
        }
        return out
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val size = readLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: throw IOException("bad chunk")
            if (size == 0) {
                while (readLine(input)?.isNotEmpty() == true) Unit
                break
            }
            out.write(readExactly(input, size))
            readLine(input)
        }
        return out.toByteArray()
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
