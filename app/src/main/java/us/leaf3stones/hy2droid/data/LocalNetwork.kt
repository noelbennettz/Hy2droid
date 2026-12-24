package us.leaf3stones.hy2droid.data

/**
 * Decides whether a profile's server address is a local-network destination.
 *
 * Android 17 (API 37) blocks sockets to LAN addresses for apps targeting API 37
 * unless `ACCESS_LOCAL_NETWORK` is granted. A Hysteria server can live on the
 * user's LAN, a CGNAT/tailnet range or an mDNS name, so the app has to request
 * that permission before connecting to such a node — and tell the user when a
 * previous denial left it off.
 *
 * Only literal addresses and local-looking names are checked here; a public
 * hostname that resolves to a LAN address through split-horizon DNS cannot be
 * recognised without doing DNS on the UI thread, and the system still reports
 * the blocked connection.
 *
 * Pure Kotlin: unit-testable on the JVM.
 */
object LocalNetwork {

    /** True when [server] (a profile's server, optionally with `:port`) looks local. */
    fun requiresPermission(server: String): Boolean {
        val host = hostOf(server)
        if (host.isEmpty()) return false
        ipv4Octets(host)?.let { return isLocalIpv4(it) }
        if (':' in host) return isLocalIpv6(host)
        return isLocalName(host)
    }

    /** The host part of a `host`, `host:port` or bracketed IPv6 server string. */
    private fun hostOf(server: String): String {
        val s = server.trim()
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            return if (end > 1) s.substring(1, end) else s
        }
        // A bare IPv6 literal has at least two colons and no port to strip.
        if (s.count { it == ':' } >= 2) return s
        val colon = s.indexOf(':')
        return if (colon > 0) s.substring(0, colon) else s
    }

    private fun ipv4Octets(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0..3) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
            val value = part.toInt()
            if (value > 255) return null
            octets[i] = value
        }
        return octets
    }

    private fun isLocalIpv4(octets: IntArray): Boolean {
        val a = octets[0]
        val b = octets[1]
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127) ||
            a in 224..239
    }

    private fun isLocalIpv6(host: String): Boolean {
        val addr = host.substringBefore('%').lowercase()
        val mapped = addr.removePrefix("::ffff:")
        if (mapped != addr) {
            return ipv4Octets(mapped)?.let { isLocalIpv4(it) } ?: false
        }
        val first = addr.substringBefore(':').toIntOrNull(16) ?: return false
        return (first and 0xFE00) == 0xFC00 || // fc00::/7 unique local
            (first and 0xFFC0) == 0xFE80 || // fe80::/10 link-local
            (first and 0xFF00) == 0xFF00 // ff00::/8 multicast
    }

    private fun isLocalName(host: String): Boolean {
        val name = host.trimEnd('.').lowercase()
        if (name.isEmpty() || name == "localhost" || name.endsWith(".localhost")) return false
        return name.endsWith(".local") ||
            name.endsWith(".lan") ||
            name.endsWith(".home") ||
            name.endsWith(".internal") ||
            !name.contains('.')
    }
}
