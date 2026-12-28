package com.universalmedialibrary.ui.settings

import kotlinx.coroutines.TimeoutCancellationException
import retrofit2.HttpException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_SERVER_ERROR_START = 500
private const val MAX_ERROR_LENGTH = 140

/**
 * Formats connection and authentication failures into concise, actionable messages
 * while ensuring sensitive values (passwords, API keys, authorization headers) are never surfaced.
 */
object ConnectionErrorFormatter {

    private val sensitivePattern = Regex(
        pattern = "(?i)(password|passwd|pw|token|api[_-]?key|authorization|bearer|basic)\\s*[:=]\\s*\\S+",
        option = RegexOption.IGNORE_CASE
    )

    fun format(
        error: Throwable?,
        host: String = "",
        port: Int? = null
    ): String {
        val targetHost = host.trim().ifBlank { "server" }
        val portHint = if (port != null && port > 0) " or port $port" else ""
        val rootCause = unwrapCause(error)
        val rawMessage = rootCause?.message.orEmpty()

        return when {
            isUnauthorized(rootCause, rawMessage) -> "Invalid username or password"
            isForbidden(rootCause, rawMessage) -> "Access denied — check account permissions"
            isNotFound(rootCause, rawMessage) -> "Endpoint or share not found on $targetHost"
            isTimeout(rootCause) -> "Connection timed out for $targetHost$portHint"
            isUnreachable(rootCause, rawMessage) -> "Couldn't reach $targetHost — check host$portHint"
            rootCause is SSLException ->
                "SSL/TLS error connecting to $targetHost — check HTTPS certificate"
            isServerError(rootCause) ->
                "Server error (${(rootCause as HttpException).code()}) from $targetHost"
            rawMessage.isNotBlank() -> sanitizeMessage(rawMessage, targetHost)
            else -> "Couldn't reach $targetHost — check host$portHint"
        }
    }

    private fun isTimeout(error: Throwable?): Boolean =
        error is TimeoutCancellationException || error is SocketTimeoutException

    private fun isUnreachable(error: Throwable?, message: String): Boolean =
        error is UnknownHostException ||
            error is ConnectException ||
            error is NoRouteToHostException ||
            isUnreachableMessage(message)

    private fun isServerError(error: Throwable?): Boolean =
        error is HttpException && error.code() >= HTTP_SERVER_ERROR_START

    private fun unwrapCause(error: Throwable?): Throwable? {
        var current = error
        var depth = 0
        while (current?.cause != null && current.cause !== current && depth < MAX_UNWRAP_DEPTH) {
            if (current is HttpException || current is TimeoutCancellationException || current is SSLException) {
                break
            }
            current = current.cause
            depth++
        }
        return current
    }

    private fun isUnauthorized(error: Throwable?, message: String): Boolean {
        if (error is HttpException && error.code() == HTTP_UNAUTHORIZED) return true
        val lower = message.lowercase()
        return lower.contains("401") ||
            lower.contains("unauthorized") ||
            lower.contains("logon failure") ||
            lower.contains("bad password") ||
            lower.contains("invalid username")
    }

    private fun isForbidden(error: Throwable?, message: String): Boolean {
        if (error is HttpException && error.code() == HTTP_FORBIDDEN) return true
        val lower = message.lowercase()
        return lower.contains("403") ||
            lower.contains("forbidden") ||
            lower.contains("access is denied")
    }

    private fun isNotFound(error: Throwable?, message: String): Boolean {
        if (error is HttpException && error.code() == HTTP_NOT_FOUND) return true
        val lower = message.lowercase()
        return lower.contains("404") ||
            lower.contains("bad network name") ||
            lower.contains("share was not found") ||
            lower.contains("does not exist")
    }

    private fun isUnreachableMessage(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("failed to connect") ||
            lower.contains("unable to resolve host") ||
            lower.contains("connection refused") ||
            lower.contains("network is unreachable") ||
            lower.contains("no route to host")
    }

    private fun sanitizeMessage(rawMessage: String, targetHost: String): String {
        val redacted = sensitivePattern.replace(rawMessage, "$1=[redacted]")
            .replace("\n", " ")
            .trim()
        if (redacted.isBlank()) {
            return "Couldn't reach $targetHost"
        }
        return if (redacted.length > MAX_ERROR_LENGTH) {
            redacted.take(MAX_ERROR_LENGTH - 1).trimEnd() + "…"
        } else {
            redacted
        }
    }

    private const val MAX_UNWRAP_DEPTH = 5
}
