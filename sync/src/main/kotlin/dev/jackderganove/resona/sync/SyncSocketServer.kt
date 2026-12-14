package dev.jackderganove.resona.sync

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Minimal HTTP/1.1 server for the sync endpoints (POST only, Content-Length bodies,
 * Connection: close). Used on Android, which has no com.sun.net.httpserver.
 * [handler] gets path, body and the caller's address and returns status + body.
 */
class SyncSocketServer(
    private val handler: (path: String, body: String, remoteHost: String?) -> Pair<Int, String>,
    private val maxBody: Int = 64 * 1024 * 1024,
) : AutoCloseable {
    @Volatile private var socket: ServerSocket? = null
    private var pool: ExecutorService? = null

    val port: Int get() = socket?.localPort ?: 0
    val running: Boolean get() = socket?.isClosed == false

    /** Binds [preferredPort], or any free port if that one is taken. Returns the port. */
    @Synchronized
    fun start(preferredPort: Int = SyncProtocol.DEFAULT_PORT): Int {
        socket?.let { if (!it.isClosed) return it.localPort }
        val s =
            try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(preferredPort))
                }
            } catch (e: IOException) {
                ServerSocket(0)
            }
        socket = s
        val p = Executors.newFixedThreadPool(2) { r -> Thread(r, "sync-server").apply { isDaemon = true } }
        pool = p
        Thread({
            while (!s.isClosed) {
                val client =
                    try {
                        s.accept()
                    } catch (e: SocketException) {
                        break
                    } catch (e: IOException) {
                        continue
                    }
                p.execute { serve(client) }
            }
        }, "sync-accept").apply { isDaemon = true }.start()
        return s.localPort
    }

    private fun serve(client: Socket) {
        client.use { c ->
            try {
                c.soTimeout = 30_000
                val input = BufferedInputStream(c.getInputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                val method = parts.getOrNull(0).orEmpty()
                val path = parts.getOrNull(1).orEmpty().substringBefore('?')
                var length = 0
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.substringBefore(':').trim().equals("content-length", ignoreCase = true)) {
                        length = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                val (status, body) =
                    when {
                        method != "POST" -> 405 to ""
                        length < 0 || length > maxBody -> 413 to ""
                        else -> {
                            val bytes = ByteArray(length)
                            var off = 0
                            while (off < length) {
                                val r = input.read(bytes, off, length - off)
                                if (r == -1) throw IOException("short body")
                                off += r
                            }
                            handler(path, String(bytes, Charsets.UTF_8), c.inetAddress?.hostAddress)
                        }
                    }
                val out = body.toByteArray(Charsets.UTF_8)
                val head =
                    "HTTP/1.1 $status ${reason(status)}\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n"
                c.getOutputStream().apply {
                    write(head.toByteArray(Charsets.US_ASCII))
                    write(out)
                    flush()
                }
            } catch (e: IOException) {
                // client went away
            }
        }
    }

    private fun reason(status: Int) =
        when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            else -> "Error"
        }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString(Charsets.US_ASCII.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 16_384) throw IOException("header too long")
        }
        return buf.toString(Charsets.US_ASCII.name())
    }

    @Synchronized
    override fun close() {
        runCatching { socket?.close() }
        socket = null
        pool?.shutdownNow()
        pool = null
    }
}
