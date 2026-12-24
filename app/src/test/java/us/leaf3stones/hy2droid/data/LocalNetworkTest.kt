package us.leaf3stones.hy2droid.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {

    @Test
    fun privateCgnatLinkLocalAndMulticastIpv4NeedPermission() {
        assertTrue(LocalNetwork.requiresPermission("10.0.0.5"))
        assertTrue(LocalNetwork.requiresPermission("172.16.0.1"))
        assertTrue(LocalNetwork.requiresPermission("172.31.255.254"))
        assertTrue(LocalNetwork.requiresPermission("192.168.1.10"))
        assertTrue(LocalNetwork.requiresPermission("169.254.1.1"))
        assertTrue(LocalNetwork.requiresPermission("100.64.0.1"))
        assertTrue(LocalNetwork.requiresPermission("100.127.255.254"))
        assertTrue(LocalNetwork.requiresPermission("224.0.0.251"))
        assertTrue(LocalNetwork.requiresPermission("192.168.1.5:8443"))
    }

    @Test
    fun publicIpv4AndLoopbackDoNotNeedPermission() {
        assertFalse(LocalNetwork.requiresPermission("8.8.8.8"))
        assertFalse(LocalNetwork.requiresPermission("1.1.1.1:443"))
        assertFalse(LocalNetwork.requiresPermission("172.32.0.1"))
        assertFalse(LocalNetwork.requiresPermission("100.128.0.1"))
        assertFalse(LocalNetwork.requiresPermission("127.0.0.1"))
        assertFalse(LocalNetwork.requiresPermission("127.0.0.1:8080"))
        assertFalse(LocalNetwork.requiresPermission("0.0.0.0"))
    }

    @Test
    fun localIpv6FormsNeedPermission() {
        assertTrue(LocalNetwork.requiresPermission("fd00:6879:6472:6f69::1"))
        assertTrue(LocalNetwork.requiresPermission("[fd00::1]:443"))
        assertTrue(LocalNetwork.requiresPermission("fe80::1"))
        assertTrue(LocalNetwork.requiresPermission("fe80::1%wlan0"))
        assertTrue(LocalNetwork.requiresPermission("ff02::1"))
        assertTrue(LocalNetwork.requiresPermission("::ffff:192.168.1.5"))
        assertFalse(LocalNetwork.requiresPermission("::1"))
        assertFalse(LocalNetwork.requiresPermission("2001:db8::1"))
        assertFalse(LocalNetwork.requiresPermission("[2606:4700:4700::1111]:443"))
    }

    @Test
    fun localNamesAndSingleLabelHostsNeedPermission() {
        assertTrue(LocalNetwork.requiresPermission("nas.local"))
        assertTrue(LocalNetwork.requiresPermission("hy2.lan"))
        assertTrue(LocalNetwork.requiresPermission("router.home"))
        assertTrue(LocalNetwork.requiresPermission("proxy.internal"))
        assertTrue(LocalNetwork.requiresPermission("hysteria-server"))
        assertTrue(LocalNetwork.requiresPermission("nas.local:8443"))
        assertFalse(LocalNetwork.requiresPermission("example.com"))
        assertFalse(LocalNetwork.requiresPermission("localhost"))
        assertFalse(LocalNetwork.requiresPermission("localhost:443"))
        assertFalse(LocalNetwork.requiresPermission(""))
    }
}
