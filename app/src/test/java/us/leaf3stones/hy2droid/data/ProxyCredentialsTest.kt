package us.leaf3stones.hy2droid.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ProxyCredentialsTest {

    @Test
    fun `random creates independent 128-bit hex credentials`() {
        val first = ProxyCredentials.random()
        val second = ProxyCredentials.random()
        val hex = Regex("^[0-9a-f]{32}$")

        assertTrue(hex.matches(first.username))
        assertTrue(hex.matches(first.password))
        assertNotEquals(first.username, first.password)
        assertNotEquals(first.username, second.username)
        assertNotEquals(first.password, second.password)
    }

    @Test
    fun `basic auth header encodes username and password`() {
        val auth = ProxyCredentials("user", "pass")

        assertEquals(
            "Basic " + Base64.getEncoder().encodeToString("user:pass".toByteArray()),
            auth.basicAuthHeader(),
        )
    }

    @Test
    fun `toString hides the credentials`() {
        val text = ProxyCredentials("user", "pass").toString()

        assertTrue(!text.contains("user"))
        assertTrue(!text.contains("pass"))
    }
}
