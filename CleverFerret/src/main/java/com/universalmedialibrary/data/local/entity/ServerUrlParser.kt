package com.universalmedialibrary.data.local.entity

import java.net.URI
import java.net.URISyntaxException

private const val DEFAULT_HTTP_PORT = 80
private const val DEFAULT_HTTPS_PORT = 443
private const val MIN_VALID_PORT = 1
private const val MAX_VALID_PORT = 65535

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
