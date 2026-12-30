package us.leaf3stones.hy2droid.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import us.leaf3stones.hy2droid.data.LanRanges
import us.leaf3stones.hy2droid.data.SettingsStore

/** Which resolver list is pushed into the TUN, and why it is safe to push. */
class DnsModeTest {

    @Test
    fun `a custom server wins when enabled`() {
        assertEquals(DnsMode.Custom, dnsMode(customEnabled = true))
    }

    @Test
    fun `the built-in public resolvers are the default when nothing custom is set`() {
        assertEquals(DnsMode.Forwarded, dnsMode(customEnabled = false))
    }

    @Test
    fun `forwarded mode pushes both stacks of both public resolvers`() {
        assertEquals(
            listOf(
                "9.9.9.9",
                "2620:fe::fe",
                "1.1.1.1",
                "2606:4700:4700::1111",
            ),
            dnsServersFor(DnsMode.Forwarded, "8.8.8.8", "8.8.4.4"),
        )
        assertEquals(
            SettingsStore.DEFAULT_DNS_SERVERS,
            dnsServersFor(DnsMode.Forwarded, "", ""),
        )
        assertEquals(SettingsStore.DEFAULT_DNS_PRIMARY_V6, "2620:fe::fe")
        assertEquals(SettingsStore.DEFAULT_DNS_SECONDARY_V6, "2606:4700:4700::1111")
    }

    @Test
    fun `custom mode keeps the user order and drops blanks`() {
        assertEquals(
            listOf("1.0.0.1", "2606:4700:4700::1111"),
            dnsServersFor(DnsMode.Custom, " 1.0.0.1 ", "2606:4700:4700::1111"),
        )
        assertEquals(
            listOf("1.0.0.1"),
            dnsServersFor(DnsMode.Custom, "1.0.0.1", "  "),
        )
    }

    @Test
    fun `custom mode never falls back to an empty list`() {
        // An empty DNS list makes Android resolve through the underlying network,
        // i.e. a leak; the defaults are the safe answer.
        assertEquals(SettingsStore.DEFAULT_DNS_SERVERS, dnsServersFor(DnsMode.Custom, "", ""))
        assertEquals(SettingsStore.DEFAULT_DNS_SERVERS, dnsServersFor(DnsMode.Custom, " ", ""))
    }

    @Test
    fun `the tun address is outside every lan range`() {
        // Otherwise the VPN's own connected route shadows the excluded range and
        // "bypass local network" silently stops working for that subnet.
        for ((network, prefix) in LanRanges.IPV4) {
            assertFalse(
                "${Tun.IPV4} must not be inside $network/$prefix",
                inPrefix(Tun.IPV4, network, prefix),
            )
        }
    }

    private fun inPrefix(address: String, network: String, prefix: Int): Boolean {
        val mask = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return (toLong(address) and mask) == (toLong(network) and mask)
    }

    private fun toLong(address: String): Long {
        val parts = address.split('.')
        require(parts.size == 4) { "not an IPv4 address: $address" }
        return parts.fold(0L) { acc, part -> (acc shl 8) or part.toLong() }
    }
}
