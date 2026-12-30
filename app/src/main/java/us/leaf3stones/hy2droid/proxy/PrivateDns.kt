package us.leaf3stones.hy2droid.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetAddress

/**
 * Detects whether system Private DNS (DoT) is actually in use on an underlying
 * network. With Private DNS active, queries go straight to the DoT resolver
 * instead of port 53, so the router sees bare IP flows and cannot apply domain
 * rules; the user confirms that trade-off before connecting.
 *
 * `mode != off` is not enough: opportunistic mode falls back to cleartext DNS
 * when the network has no DoT server, in which case queries still reach port
 * 53 and split routing works normally.
 */
object PrivateDns {
    fun isEffective(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return try {
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                ) {
                    continue
                }
                val lp = cm.getLinkProperties(network) ?: continue
                if (lp.isPrivateDnsActive && !lp.privateDnsServerName.isNullOrBlank()) return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * DNS servers of the non-VPN networks, used by the router for listed direct
 * domains: resolving them on the underlying network returns local CDN answers
 * instead of answers shaped by the exit server.
 */
fun underlyingDnsServers(context: Context): List<String> {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
    val out = LinkedHashSet<String>()
    try {
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            ) {
                continue
            }
            val lp = cm.getLinkProperties(network) ?: continue
            for (addr in lp.dnsServers) addServer(out, addr)
        }
    } catch (_: Exception) {
        // Best effort: the caller falls back to the configured resolvers.
    }
    return out.toList()
}

private fun addServer(out: MutableSet<String>, addr: InetAddress) {
    if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress) return
    val host = addr.hostAddress?.substringBefore('%') ?: return
    if (host.isEmpty()) return
    out += if (host.contains(':')) "[$host]:53" else "$host:53"
}
