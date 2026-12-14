package com.universalmedialibrary.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

class ConnectionErrorFormatterTest {

    @Test
    fun `formats unreachable host with host and port hint`() {
        val message = ConnectionErrorFormatter.format(
            error = ConnectException("failed to connect to /192.168.1.40"),
            host = "192.168.1.40",
            port = 445
        )
        assertThat(message).isEqualTo("Couldn't reach 192.168.1.40 — check host or port 445")
    }

    @Test
    fun `formats unauthorized error clearly`() {
        val message = ConnectionErrorFormatter.format(
            error = Exception("WebDAV request failed: 401 Unauthorized"),
            host = "cloud.home.lan",
            port = 443
        )
        assertThat(message).isEqualTo("Invalid username or password")
    }

    @Test
    fun `formats timeout and ssl errors clearly`() {
        assertThat(
            ConnectionErrorFormatter.format(SocketTimeoutException("timeout"), "192.168.1.40", 8096)
        ).isEqualTo("Connection timed out for 192.168.1.40 or port 8096")

        assertThat(
            ConnectionErrorFormatter.format(SSLHandshakeException("cert error"), "jelly.home.lan", 443)
        ).isEqualTo("SSL/TLS error connecting to jelly.home.lan — check HTTPS certificate")
    }

    @Test
    fun `redacts passwords and tokens from unexpected exception messages`() {
        val message = ConnectionErrorFormatter.format(
            error = IllegalStateException("Request failed with password=superSecret123 token=abc999"),
            host = "jelly.home.lan",
            port = 443
        )
        assertThat(message).doesNotContain("superSecret123")
        assertThat(message).doesNotContain("abc999")
        assertThat(message).contains("[redacted]")
    }
}
