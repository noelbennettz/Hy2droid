package us.leaf3stones.hy2droid.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.leaf3stones.hy2droid.data.ProxyCredentials

class RouterConfigTest {

    @Test
    fun `router config wires hev to the router and the router to the core`() {
        val json = RouterConfig.build(
            listenAuth = ProxyCredentials("hev-user", "hev-pass"),
            routerPort = 41000,
            coreAuth = ProxyCredentials("core-user", "core-pass"),
            splitList = "china",
            directDns = listOf("192.168.1.1:53", "[240e::1]:53"),
        )

        assertTrue(json.contains("\"address\": \"127.0.0.1\", \"port\": 41000"))
        assertTrue(json.contains("\"username\": \"hev-user\", \"password\": \"hev-pass\""))
        assertTrue(json.contains("\"port\": 1080"))
        assertTrue(json.contains("\"username\": \"core-user\", \"password\": \"core-pass\""))
        assertTrue(json.contains("\"direct\": [\"192.168.1.1:53\", \"[240e::1]:53\"]"))
        assertTrue(json.contains("\"proxy\": [\"1.1.1.1:53\"]"))
        assertTrue(json.contains("\"list\": \"china\""))
        assertTrue(json.contains("\"final\": \"proxy\""))
        assertFalse(json.contains("mapdns"))
    }

    @Test
    fun `blank direct DNS falls back to the default resolvers`() {
        val json = RouterConfig.build(
            listenAuth = ProxyCredentials("u", "p"),
            routerPort = 41001,
            coreAuth = ProxyCredentials("cu", "cp"),
            splitList = "none",
            directDns = listOf(" ", ""),
        )

        assertTrue(
            json.contains(
                "\"direct\": [\"9.9.9.9:53\", \"[2620:fe::fe]:53\", " +
                    "\"1.1.1.1:53\", \"[2606:4700:4700::1111]:53\"]",
            ),
        )
    }

    @Test
    fun `bare resolver addresses and explicit host ports are normalised`() {
        assertEquals("9.9.9.9:53", RouterConfig.hostPort("9.9.9.9"))
        assertEquals("2620:fe::fe".let { "[$it]:53" }, RouterConfig.hostPort("2620:fe::fe"))
        assertEquals("[240e::1]:53", RouterConfig.hostPort("[240e::1]:53"))
        assertEquals("192.168.1.1:53", RouterConfig.hostPort("192.168.1.1:53"))
        assertEquals("", RouterConfig.hostPort("  "))
    }

    @Test
    fun `unknown list and special characters are handled`() {
        val json = RouterConfig.build(
            listenAuth = ProxyCredentials("u\"x", "p\\y\n"),
            routerPort = 41002,
            coreAuth = ProxyCredentials("cu", "cp"),
            splitList = "bogus",
            directDns = listOf("1.1.1.1:53"),
        )

        assertTrue(json.contains("\"list\": \"none\""))
        assertTrue(json.contains("\"username\": \"u\\\"x\""))
        assertTrue(json.contains("\"password\": \"p\\\\y\\n\""))
    }
}
