package com.universalmedialibrary.data.local.entity

import java.net.URI
import java.net.URISyntaxException

private const val DEFAULT_HTTP_PORT = 80
private const val DEFAULT_HTTPS_PORT = 443
private const val MIN_VALID_PORT = 1
private const val MAX_VALID_PORT = 65535
private const val IPV4_OCTET_COUNT = 4
private const val IPV4_MAX_OCTET = 255
private const val PRIVATE_10_FIRST_OCTET = 10
private const val LOOPBACK_FIRST_OCTET = 127
private const val PRIVATE_172_FIRST_OCTET = 172
private const val PRIVATE_172_MIN_SECOND_OCTET = 16
private const val PRIVATE_172_MAX_SECOND_OCTET = 31
private const val PRIVATE_192_FIRST_OCTET = 192
private const val PRIVATE_192_SECOND_OCTET = 168
private const val LINK_LOCAL_FIRST_OCTET = 169
private const val LINK_LOCAL_SECOND_OCTET = 254

/**
 * Parsed representation of a media server URL preserving scheme, host, port, and base path.
 */
data class ParsedServerUrl(
    val scheme: String,
    val host: String,
    val port: Int,
    val basePath: String = ""
) {
    val url: String
        get() = buildServerUrl(scheme = scheme, host = host, port = port, basePath = basePath)
}

/**
 * Builds a normalized server URL preserving scheme and optional base path.
 * Omits standard ports (80 for HTTP, 443 for HTTPS) for clean reverse-proxy URLs.
 */
fun buildServerUrl(
    scheme: String,
    host: String,
    port: Int,
    basePath: String = ""
): String {
    val normalizedScheme = scheme.trim().lowercase().ifBlank { "http" }
    val normalizedHost = host.trim()
    val normalizedBasePath = normalizeBasePath(basePath)
    val isDefaultPort = (normalizedScheme == "http" && port == DEFAULT_HTTP_PORT) ||
        (normalizedScheme == "https" && port == DEFAULT_HTTPS_PORT)
    val portSuffix = if (port in MIN_VALID_PORT..MAX_VALID_PORT && !isDefaultPort) ":$port" else ""
    return "$normalizedScheme://$normalizedHost$portSuffix$normalizedBasePath"
}

/**
 * Parses a user-entered media server URL into scheme, host, port, and normalized base path.
 */
fun parseServerUrl(
    rawUrl: String,
    defaultScheme: String = "http",
    defaultPort: Int
): Result<ParsedServerUrl> {
    val trimmed = rawUrl.trim()
    val hasScheme = trimmed.contains("://")
    val candidate = if (hasScheme) trimmed else "$defaultScheme://$trimmed"

    val result = runCatching {
        require(trimmed.isNotBlank()) { "Server URL cannot be empty" }
        val uri = try {
            URI(candidate)
        } catch (e: URISyntaxException) {
            throw IllegalArgumentException("Invalid server URL format", e)
        }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "Server URL must use http:// or https://" }

        val host = uri.host?.trim().orEmpty()
        require(host.isNotBlank()) { "Server URL must include a valid host" }

        val resolvedPort = when {
            uri.port in MIN_VALID_PORT..MAX_VALID_PORT -> uri.port
            uri.port != -1 -> throw IllegalArgumentException("Server port must be between 1 and 65535")
            hasScheme && scheme == "https" -> DEFAULT_HTTPS_PORT
            else -> defaultPort
        }

        ParsedServerUrl(
            scheme = scheme,
            host = host,
            port = resolvedPort,
            basePath = normalizeBasePath(uri.rawPath.orEmpty())
        )
    }
    return result
}

internal fun normalizeBasePath(rawPath: String): String {
    val cleaned = rawPath.trim().trimEnd('/')
    if (cleaned.isEmpty() || cleaned == "/") {
        return ""
    }
    return if (cleaned.startsWith("/")) cleaned else "/$cleaned"
}

/**
 * Returns true when [host] refers to a loopback, RFC 1918 private LAN, link-local,
 * or local-domain host where explicit cleartext HTTP may be permitted with a user warning.
 */
fun isPrivateOrLocalHost(host: String): Boolean {
    val normalized = host.trim().trim('[', ']').lowercase()
    return normalized.isNotEmpty() && (
        normalized == "localhost" ||
            normalized == "::1" ||
            isPrivateIpv6(normalized) ||
            isPrivateIpv4(normalized) ||
            isLocalHostname(normalized)
        )
}

private fun isPrivateIpv4(host: String): Boolean {
    val octets = host.split('.').mapNotNull { it.toIntOrNull() }
    val isValidIpv4 = octets.size == IPV4_OCTET_COUNT && octets.all { it in 0..IPV4_MAX_OCTET }
    return if (!isValidIpv4) {
        false
    } else {
        val first = octets[0]
        val second = octets[1]
        when (first) {
            PRIVATE_10_FIRST_OCTET, LOOPBACK_FIRST_OCTET -> true
            PRIVATE_172_FIRST_OCTET -> second in PRIVATE_172_MIN_SECOND_OCTET..PRIVATE_172_MAX_SECOND_OCTET
            PRIVATE_192_FIRST_OCTET -> second == PRIVATE_192_SECOND_OCTET
            LINK_LOCAL_FIRST_OCTET -> second == LINK_LOCAL_SECOND_OCTET
            else -> false
        }
    }
}

private fun isPrivateIpv6(host: String): Boolean {
    if (!host.contains(':')) return false
    return host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")
}

private fun isLocalHostname(host: String): Boolean {
    val localSuffixes = listOf(".local", ".lan", ".home", ".internal", ".home.arpa")
    if (localSuffixes.any { host.endsWith(it) }) return true
    return !host.contains('.') && !host.contains(':')
}
