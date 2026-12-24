package us.leaf3stones.hy2droid.data

import java.security.SecureRandom
import java.util.Base64

/**
 * Per-session credentials for the core's local SOCKS5 and HTTP listeners.
 *
 * Android's loopback is shared by every app on the device, so a listener on
 * 127.0.0.1 is reachable by any installed app. Hysteria and hev-socks5-tunnel
 * both understand username/password authentication, so each tun session gets
 * fresh random credentials; only the same-UID tunnel engine and the app's own
 * probes know them.
 */
class ProxyCredentials(val username: String, val password: String) {

    /** Value for an HTTP `Proxy-Authorization: Basic ...` header. */
    fun basicAuthHeader(): String = "Basic " + Base64.getEncoder()
        .encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    /** Never let an accidental log or crash report print the credentials. */
    override fun toString(): String = "ProxyCredentials(redacted)"

    companion object {
        private const val TOKEN_BYTES = 16
        private const val HEX = "0123456789abcdef"

        /** Fresh 128-bit username and password, encoded as lowercase hex. */
        fun random(random: SecureRandom = SecureRandom()): ProxyCredentials {
            val user = ByteArray(TOKEN_BYTES).also(random::nextBytes)
            val pass = ByteArray(TOKEN_BYTES).also(random::nextBytes)
            return ProxyCredentials(hex(user), hex(pass))
        }

        private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }
}
