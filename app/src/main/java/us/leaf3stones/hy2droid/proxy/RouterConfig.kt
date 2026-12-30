package us.leaf3stones.hy2droid.proxy

import us.leaf3stones.hy2droid.data.HysteriaConfigBuilder
import us.leaf3stones.hy2droid.data.ProxyCredentials
import us.leaf3stones.hy2droid.data.SettingsStore
import us.leaf3stones.hy2droid.data.SplitRouting

/**
 * Renders the router sidecar's JSON config. The router sits between
 * tun2socks (as a SOCKS5 server) and the Hysteria core (as a SOCKS5 client):
 * it intercepts port 53, keeps the domain-name routing rules and sends
 * unlisted destinations through the core.
 *
 * Pure Kotlin: unit-testable on the JVM, like HysteriaConfigBuilder.
 */
object RouterConfig {
    /** Public resolvers queried through the Hysteria core for proxied names. */
    val DEFAULT_PROXY_DNS = listOf("1.1.1.1:53")

    fun build(
        listenAuth: ProxyCredentials,
        routerPort: Int,
        coreAuth: ProxyCredentials,
        corePort: Int = HysteriaConfigBuilder.DEFAULT_SOCKS_PORT,
        splitList: String,
        directDns: List<String>,
    ): String {
        val direct = directDns.map { hostPort(it) }.filter { it.isNotEmpty() }.distinct()
        val dns = if (direct.isEmpty()) {
            SettingsStore.DEFAULT_DNS_SERVERS.map { hostPort(it) }
        } else {
            direct
        }
        return buildString {
            append("{\n")
            append("  \"listen\": {")
            append("\"address\": \"127.0.0.1\", ")
            append("\"port\": ").append(routerPort).append(", ")
            append("\"username\": ").append(quote(listenAuth.username)).append(", ")
            append("\"password\": ").append(quote(listenAuth.password))
            append("},\n")
            append("  \"proxy\": {")
            append("\"address\": \"127.0.0.1\", ")
            append("\"port\": ").append(corePort).append(", ")
            append("\"username\": ").append(quote(coreAuth.username)).append(", ")
            append("\"password\": ").append(quote(coreAuth.password))
            append("},\n")
            append("  \"dns\": {\"direct\": [")
            append(dns.joinToString(", ") { quote(it) })
            append("], \"proxy\": [")
            append(DEFAULT_PROXY_DNS.joinToString(", ") { quote(it) })
            append("]},\n")
            append("  \"rules\": {\"list\": ")
            append(quote(SplitRouting.normalize(splitList)))
            append(", \"final\": \"proxy\"}\n")
            append("}\n")
        }
    }

    /**
     * Normalise a resolver entry to host:port. Bare IPv4 and IPv6 addresses
     * (the settings store keeps addresses, not sockets) get port 53; entries
     * that already carry a port are kept as they are.
     */
    internal fun hostPort(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("[")) {
            return if (s.contains("]:")) s else "$s:53"
        }
        val colons = s.count { it == ':' }
        if (colons == 1) {
            val port = s.substringAfterLast(':')
            if (port.isNotEmpty() && port.all { it.isDigit() }) return s
        }
        return if (s.contains(':')) "[$s]:53" else "$s:53"
    }

    /** JSON string literal with control characters escaped. */
    fun quote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u")
                    sb.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
