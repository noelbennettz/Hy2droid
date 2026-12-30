package us.leaf3stones.hy2droid.proxy

import us.leaf3stones.hy2droid.data.SettingsStore

/**
 * Where names inside the tunnel are resolved.
 *
 * The old in-tunnel fake-IP resolver (`hev`'s `mapdns`) is gone: names are
 * always forwarded to real resolvers, either the built-in public pair or the
 * user's own. Split routing intercepts those queries in the router module.
 */
enum class DnsMode {
    /** Real public resolvers pushed into the TUN; every lookup costs a round trip. */
    Forwarded,

    /** The user's own primary/secondary. */
    Custom,
}

/** Pure decision, unit-tested; keeps [Hysteria2VpnService] free of branching. */
fun dnsMode(customEnabled: Boolean): DnsMode =
    if (customEnabled) DnsMode.Custom else DnsMode.Forwarded

/**
 * The resolver list pushed into the TUN for [mode]. Never empty: Android has no
 * "no DNS means use the tunnel" mode, so an empty list makes the queries fall
 * back to the underlying network and leak.
 */
fun dnsServersFor(
    mode: DnsMode,
    primary: String,
    secondary: String,
): List<String> = when (mode) {
    DnsMode.Forwarded -> SettingsStore.DEFAULT_DNS_SERVERS

    DnsMode.Custom -> listOf(primary, secondary)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .ifEmpty { SettingsStore.DEFAULT_DNS_SERVERS }
}
