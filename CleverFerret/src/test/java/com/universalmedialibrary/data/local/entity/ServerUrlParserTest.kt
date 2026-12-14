package com.universalmedialibrary.data.local.entity

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ServerUrlParserTest {

    @Test
    fun `parseServerUrl preserves https scheme, custom port, and base path`() {
        val parsed = parseServerUrl(
            rawUrl = "https://media.example.com:8920/jellyfin/",
            defaultScheme = "http",
            defaultPort = 8096
        ).getOrThrow()

        assertThat(parsed.scheme).isEqualTo("https")
        assertThat(parsed.host).isEqualTo("media.example.com")
        assertThat(parsed.port).isEqualTo(8920)
        assertThat(parsed.basePath).isEqualTo("/jellyfin")
        assertThat(parsed.url).isEqualTo("https://media.example.com:8920/jellyfin")
    }

    @Test
    fun `parseServerUrl defaults https port to 443 and omits standard port in built url`() {
        val parsed = parseServerUrl(
            rawUrl = "https://media.example.com/emby",
            defaultScheme = "http",
            defaultPort = 8096
        ).getOrThrow()

        assertThat(parsed.scheme).isEqualTo("https")
        assertThat(parsed.host).isEqualTo("media.example.com")
        assertThat(parsed.port).isEqualTo(443)
        assertThat(parsed.basePath).isEqualTo("/emby")
        assertThat(parsed.url).isEqualTo("https://media.example.com/emby")
    }

    @Test
    fun `parseServerUrl preserves http scheme and explicit port`() {
        val parsed = parseServerUrl(
            rawUrl = "http://192.168.1.40:8096",
            defaultScheme = "http",
            defaultPort = 8096
        ).getOrThrow()

        assertThat(parsed.scheme).isEqualTo("http")
        assertThat(parsed.host).isEqualTo("192.168.1.40")
        assertThat(parsed.port).isEqualTo(8096)
        assertThat(parsed.basePath).isEmpty()
        assertThat(parsed.url).isEqualTo("http://192.168.1.40:8096")
    }

    @Test
    fun `parseServerUrl rejects unsupported schemes and blank URLs`() {
        assertThat(parseServerUrl("", defaultPort = 8096).isFailure).isTrue()
        assertThat(parseServerUrl("ftp://192.168.1.40:21", defaultPort = 8096).isFailure).isTrue()
    }

    @Test
    fun `server entities build URLs preserving scheme and base path`() {
        val jellyfin = JellyfinServer(
            name = "Home Jellyfin",
            host = "jelly.home.lan",
            port = 443,
            scheme = "https",
            basePath = "/jf"
        )
        val emby = EmbyServer(
            name = "Home Emby",
            host = "192.168.1.50",
            port = 8920,
            scheme = "https"
        )
        val plex = PlexServer(
            name = "Local Plex",
            host = "192.168.1.60",
            port = 32400,
            token = "tok",
            scheme = "http"
        )
        val yaacc = YaaccServer(
            name = "Den DLNA",
            host = "192.168.1.70",
            port = 8200,
            scheme = "http"
        )

        assertThat(jellyfin.url).isEqualTo("https://jelly.home.lan/jf")
        assertThat(emby.url).isEqualTo("https://192.168.1.50:8920")
        assertThat(plex.url).isEqualTo("http://192.168.1.60:32400")
        assertThat(yaacc.url).isEqualTo("http://192.168.1.70:8200")
    }
}
