package us.leaf3stones.hy2droid.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HysteriaUriTest {

    @Test
    fun `parses a full share link`() {
        val profile = HysteriaUri.parse(
            "hysteria2://mypass@example.com:8443/?sni=sni.example.com" +
                "&obfs=salamander&obfs-password=ob&insecure=1#My%20Node",
        )


        requireNotNull(profile)
        assertEquals("example.com", profile.server)
        assertEquals(8443, profile.port)
        assertEquals("mypass", profile.auth)
        assertEquals("sni.example.com", profile.sni)
        assertEquals("ob", profile.obfsPassword)
        assertTrue(profile.insecure)
        assertEquals("My Node", profile.name)
    }

    @Test
    fun `parses a minimal share link`() {
        val profile = HysteriaUri.parse("hysteria2://pass@host.example:443")

        requireNotNull(profile)
        assertEquals("host.example", profile.server)
        assertEquals(443, profile.port)
        assertEquals("pass", profile.auth)
        assertEquals("", profile.sni)
        assertEquals("", profile.obfsPassword)
        assertEquals("host.example", profile.name)
    }

    @Test
    fun `parses the hy2 alias used by other clients`() {
        val profile = HysteriaUri.parse("hy2://pass@alias.example:443/?sni=s#Alias")

        requireNotNull(profile)
        assertEquals("alias.example", profile.server)
        assertEquals("pass", profile.auth)
        assertEquals("s", profile.sni)
        assertEquals("Alias", profile.name)
    }

    @Test
    fun `rejects non-hysteria schemes and garbage`() {
        assertNull(HysteriaUri.parse("https://example.com"))
        assertNull(HysteriaUri.parse("not a url at all"))
    }

    @Test
    fun `out-of-range port falls back to the default`() {
        val high = requireNotNull(HysteriaUri.parse("hysteria2://pass@example.com:70000"))
        val zero = requireNotNull(HysteriaUri.parse("hysteria2://pass@example.com:0"))
        assertEquals(443, high.port)
        assertEquals(443, zero.port)
    }

    @Test
    fun `parses bandwidth from third-party links and enables Brutal`() {
        val profile = HysteriaUri.parse(
            "hysteria2://pass@example.com:443/?sni=s&up=20&down=100#Fast",
        )

        requireNotNull(profile)
        assertTrue(profile.brutal)
        assertEquals(20, profile.txMbps)
        assertEquals(100, profile.rxMbps)
        assertTrue(profile.usesBrutal)
    }

    @Test
    fun `parses legacy upmbps and tolerates units and case`() {
        val profile = HysteriaUri.parse(
            "hysteria2://pass@example.com:443/?UP=20Mbps&Down=100%20mbps",
        )

        requireNotNull(profile)
        assertEquals(20, profile.txMbps)
        assertEquals(100, profile.rxMbps)
    }

    @Test
    fun `ignores zero or broken bandwidth values`() {
        val zero = HysteriaUri.parse("hysteria2://pass@example.com:443/?up=0&down=0")
        val broken = HysteriaUri.parse("hysteria2://pass@example.com:443/?up=fast")
        val decimal = HysteriaUri.parse("hysteria2://pass@example.com:443/?up=1.5")

        requireNotNull(zero)
        requireNotNull(broken)
        requireNotNull(decimal)
        assertEquals(0, zero.txMbps)
        assertTrue(!zero.brutal)
        assertEquals(0, broken.rxMbps)
        assertTrue(!broken.brutal)
        // 1.5 Mbps must not silently become 15.
        assertEquals(0, decimal.txMbps)
        assertTrue(!decimal.brutal)
    }

    @Test
    fun `parses an IPv6 literal link and keeps the port in the authority`() {
        val withPort = HysteriaUri.parse("hysteria2://pass@[2001:db8::1]:8443/?sni=s#V6")
        val defaultPort = HysteriaUri.parse("hysteria2://pass@[2001:db8::1]/?sni=s")

        requireNotNull(withPort)
        requireNotNull(defaultPort)
        // Stored bare: the brackets belong to the `host:port` rendering.
        assertEquals("2001:db8::1", withPort.server)
        assertEquals(8443, withPort.port)
        assertEquals("[2001:db8::1]:8443", withPort.authority)
        assertEquals("V6", withPort.name)

        assertEquals("2001:db8::1", defaultPort.server)
        assertEquals(443, defaultPort.port)
        assertEquals("[2001:db8::1]:443", defaultPort.authority)
    }

    @Test
    fun `builds an IPv6 share link that round-trips`() {
        val profile = HysteriaUri.parse("hysteria2://pass@[2001:db8::1]:8443/#V6")
        requireNotNull(profile)

        val link = HysteriaUri.build(profile)

        assertTrue(link.contains("@[2001:db8::1]:8443"))
        val reparsed = HysteriaUri.parse(link)
        requireNotNull(reparsed)
        assertEquals(profile.server, reparsed.server)
        assertEquals(profile.port, reparsed.port)
        assertEquals(profile.auth, reparsed.auth)
    }

    @Test
    fun `builds a share link that round-trips`() {
        val profile = Profile(
            id = "1",
            name = "Node",
            server = "example.com",
            auth = "pass word",
            sni = "s",
            obfsPassword = "o",
            insecure = true,
        )

        val link = HysteriaUri.build(profile)

        assertTrue(link.startsWith("hysteria2://"))
        assertTrue(link.contains("@example.com:443"))
        assertTrue(link.contains("sni=s"))
        assertTrue(link.contains("insecure=1"))
        assertTrue(link.endsWith("#Node"))
    }

    @Test
    fun `literal plus and percent sequences survive a round trip`() {
        val profile = Profile(
            id = "1",
            name = "C++ 100%",
            server = "example.com",
            auth = "pa+ss 100%41",
            port = 443,
        )

        val link = HysteriaUri.build(profile)

        // Space is %20 and a literal plus is %2B: a client that does not use
        // form decoding must read the same secret back.
        assertTrue(link.contains("pa%2Bss%20100%2541@example.com:443"))
        assertTrue(link.endsWith("#C%2B%2B%20100%25"))
        val parsed = requireNotNull(HysteriaUri.parse(link))
        assertEquals(profile.auth, parsed.auth)
        assertEquals(profile.name, parsed.name)
    }

    @Test
    fun `percent escapes are decoded exactly once`() {
        // pa%2541ss is the encoded form of the literal pa%41ss; the name's %2B
        // is a literal plus. Decoding twice would turn them into paAss / C++.
        val parsed = requireNotNull(HysteriaUri.parse("hysteria2://pa%2541ss@host/#C%2B%2B"))
        assertEquals("pa%41ss", parsed.auth)
        assertEquals("C++", parsed.name)
    }

    @Test
    fun `a raw plus in userinfo and fragment is not a space`() {
        val parsed = requireNotNull(HysteriaUri.parse("hysteria2://a+b@host/#C++"))
        assertEquals("a+b", parsed.auth)
        assertEquals("C++", parsed.name)
    }

    @Test
    fun `query values keep form-encoded plus as a space`() {
        val parsed = requireNotNull(HysteriaUri.parse("hysteria2://pw@host/?obfs-password=a+b"))
        assertEquals("a b", parsed.obfsPassword)
    }

    @Test
    fun `rejects obfs types and TLS features the app cannot honour`() {
        // Only Salamander is emitted by the config builder. Importing gecko as
        // Salamander would fail with a misleading password/obfs error, and
        // silently dropping pinning or ECH would weaken or break the connection.
        assertNull(HysteriaUri.parse("hysteria2://pw@example.com/?obfs=gecko&obfs-password=x"))
        assertNull(HysteriaUri.parse("hysteria2://pw@example.com/?pinSHA256=deadbeef"))
        assertNull(HysteriaUri.parse("hysteria2://pw@example.com/?ech=AAAA"))

        val salamander = requireNotNull(
            HysteriaUri.parse("hysteria2://pw@example.com/?obfs=salamander&obfs-password=x"),
        )
        assertEquals("x", salamander.obfsPassword)
        // A legacy link with a password but no type is still Salamander.
        val legacy = requireNotNull(HysteriaUri.parse("hysteria2://pw@example.com/?obfs-password=x"))
        assertEquals("x", legacy.obfsPassword)
    }

    @Test
    fun `extracts a link from surrounding clipboard text`() {
        // Chat apps put the link in a sentence, sometimes with a line break and
        // a trailing quote; the link itself never contains a raw space.
        val text = "Here you go:\n   hysteria2://pw@example.com:8443/?sni=a.example#Node \nthanks!"
        assertEquals(
            "hysteria2://pw@example.com:8443/?sni=a.example#Node",
            HysteriaUri.extractLink(text),
        )
    }

    @Test
    fun `extracts the short hy2 alias`() {
        assertEquals("hy2://pw@example.com", HysteriaUri.extractLink("hy2://pw@example.com"))
        assertEquals("HY2://pw@example.com", HysteriaUri.extractLink("HY2://pw@example.com"))
    }

    @Test
    fun `extractLink returns null when there is no share link`() {
        assertNull(HysteriaUri.extractLink(null))
        assertNull(HysteriaUri.extractLink(""))
        assertNull(HysteriaUri.extractLink("   \n\t "))
        assertNull(HysteriaUri.extractLink("https://example.com/?x=hysteria2://a@b"))
        assertNull(HysteriaUri.extractLink("plain text with no link"))
    }
}
