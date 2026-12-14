package dev.jackderganove.resona.sync

import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object SyncProtocol {
    const val VERSION = 1
    const val SERVICE_TYPE = "_resona-sync._tcp"
    const val DEFAULT_PORT = 47_321
    const val PATH_SYNC = "/v1/sync"
    const val PATH_HELLO = "/v1/hello"

    /** Unencrypted, public: the hub's DeviceInfo (needed for manual code entry without the QR link). */
    const val PATH_INFO = "/v1/info"

    /** Requests older/newer than this are rejected (replay protection, clock skew). */
    const val MAX_SKEW_MS = 10 * 60 * 1000L

    val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
}

/** Deterministic ids so the same play is never counted twice, whichever device sends it. */
object SyncIds {
    private fun sha(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    fun eventUid(songId: String, timestampMs: Long, playedMs: Long): String = sha("e|$songId|$timestampMs|$playedMs")

    fun skipUid(songId: String, timestampMs: Long, playedMs: Long): String = sha("s|$songId|$timestampMs|$playedMs")
}

/**
 * Pairing code (12 Crockford base32 characters ≈ 60 bit, shown as XXXX-XXXX-XXXX) and the
 * AES-256-GCM key derived from it with PBKDF2-HMAC-SHA256 (salt = hub device id).
 */
object SyncCrypto {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val CODE_LENGTH = 12
    const val PBKDF2_ITERATIONS = 100_000
    private val random = SecureRandom()

    fun newCode(): String = (1..CODE_LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    /** Accepts lower case, spaces, dashes and the usual confusions (O→0, I/L→1). */
    fun normalizeCode(input: String): String? {
        val c =
            input.uppercase().filter { !it.isWhitespace() && it != '-' }
                .replace('O', '0').replace('I', '1').replace('L', '1')
        return c.takeIf { it.length == CODE_LENGTH && it.all { ch -> ch in ALPHABET } }
    }

    fun formatCode(code: String): String = code.chunked(4).joinToString("-")

    fun deriveKey(code: String, hubDeviceId: String): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), ("resona-sync/v1/" + hubDeviceId).toByteArray(), PBKDF2_ITERATIONS, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun aad(device: String, time: Long, path: String) = "resona-sync/v1|$device|$time|$path".toByteArray()

    fun seal(key: ByteArray, device: String, path: String, plaintext: ByteArray, time: Long = System.currentTimeMillis()): SyncEnvelope {
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad(device, time, path))
        val data = cipher.doFinal(plaintext)
        val b64 = Base64.getEncoder()
        return SyncEnvelope(device = device, time = time, nonce = b64.encodeToString(nonce), data = b64.encodeToString(data))
    }

    /** Throws on a wrong key, a changed body/path/device/time (GCM tag mismatch). */
    fun open(key: ByteArray, path: String, env: SyncEnvelope): ByteArray {
        val b64 = Base64.getDecoder()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b64.decode(env.nonce)))
        cipher.updateAAD(aad(env.device, env.time, path))
        return cipher.doFinal(b64.decode(env.data))
    }
}

/** resona-sync://pair?h=<host>&p=<port>&d=<hub id>&n=<hub name>&c=<code> (QR code on the hub). */
data class PairingLink(
    val host: String,
    val port: Int,
    val hubId: String,
    val hubName: String,
    val code: String,
) {
    fun toUri(): String {
        fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        return "resona-sync://pair?h=${e(host)}&p=$port&d=${e(hubId)}&n=${e(hubName)}&c=$code"
    }

    companion object {
        fun parse(text: String): PairingLink? {
            val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "resona-sync" || uri.host != "pair") return null
            val q =
                uri.rawQuery.orEmpty().split('&').mapNotNull {
                    val k = it.substringBefore('=', "")
                    if (k.isEmpty()) null else k to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }.toMap()
            val code = q["c"]?.let(SyncCrypto::normalizeCode) ?: return null
            val port = q["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val host = q["h"]?.takeIf { it.isNotBlank() } ?: return null
            val id = q["d"]?.takeIf { it.isNotBlank() } ?: return null
            return PairingLink(host, port, id, q["n"].orEmpty(), code)
        }
    }
}
