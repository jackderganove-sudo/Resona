package dev.jackderganove.resona.sync

import java.net.Inet6Address
import java.net.InetAddress

/** The sync only talks to the home network: loopback, private (RFC 1918), link-local, IPv6 ULA. */
object SyncNet {
    fun isLocal(host: String): Boolean {
        val h = host.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
        // only literal addresses (no DNS lookup): IPv4 dotted or IPv6 with ':'
        if (h.isEmpty() || !(h.contains(':') || h.all { it.isDigit() || it == '.' })) return false
        val a = runCatching { InetAddress.getByName(h) }.getOrNull() ?: return false
        if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
        if (a is Inet6Address) {
            val b = a.address
            if ((b[0].toInt() and 0xfe) == 0xfc) return true // fc00::/7
            // IPv4-mapped ::ffff:a.b.c.d
            if (b.take(10).all { it.toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1) {
                return isLocal(InetAddress.getByAddress(b.copyOfRange(12, 16)).hostAddress)
            }
        }
        return false
    }

    /** Client side: a host name is allowed only if every address it resolves to is local. */
    fun isLocalTarget(host: String): Boolean {
        if (isLocal(host)) return true
        val all = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return true // unresolvable: fails later as unreachable
        return all.isNotEmpty() && all.all { isLocal(it.hostAddress) }
    }
}
