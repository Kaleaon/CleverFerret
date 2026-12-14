package com.universalmedialibrary.services.diagnostics

/**
 * Redacts sensitive tokens, credentials, email addresses, and private local file paths
 * from diagnostic logs and error breadcrumbs before storage or export.
 */
object DiagnosticRedactor {

    private const val REDACTED = "[REDACTED]"
    private const val REDACTED_TOKEN = "[REDACTED_TOKEN]"
    private const val REDACTED_EMAIL = "[REDACTED_EMAIL]"

    private val authHeaderBearerRegex = Regex(
        pattern = """(?i)(Authorization\s*:\s*Bearer\s+)([^\s"',;}\]]+)"""
    )
    private val authHeaderBasicRegex = Regex(
        pattern = """(?i)(Authorization\s*:\s*Basic\s+)([^\s"',;}\]]+)"""
    )
    private val bearerTokenRegex = Regex(
        pattern = """(?i)\b(Bearer\s+)([A-Za-z0-9\-._~+/]+=*)"""
    )
    private val githubTokenRegex = Regex(
        pattern = """\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{16,}\b|\bgithub_pat_[A-Za-z0-9_]{16,}\b"""
    )
    private val querySecretRegex = Regex(
        pattern = "(?i)([?&](?:api[_-]?key|apikey|token|access[_-]?token|auth[_-]?token|" +
            "key|secret|password|passwd|pwd|client[_-]?secret)=)([^&\\s\"'<>]+)"
    )
    private val keyValueSecretRegex = Regex(
        pattern = "(?i)((?:api[_-]?key|apikey|access[_-]?token|auth[_-]?token|" +
            "client[_-]?secret|secret[_-]?key|password|passwd|pwd|token)\\s*[:=]\\s*[\"']?)" +
            "([^\\s\"',;}\\]]+)"
    )
    private val emailRegex = Regex(
        pattern = """\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"""
    )
    private val emulatedStoragePathRegex = Regex(
        pattern = """/storage/emulated/\d+/[^\s"'<>]+"""
    )
    private val sdcardPathRegex = Regex(
        pattern = """/sdcard/[^\s"'<>]+"""
    )
    private val androidDataPathRegex = Regex(
        pattern = """/data/(?:user/\d+|data)/[^\s"'<>]+"""
    )
    private val desktopHomePathRegex = Regex(
        pattern = """(?:/Users|/home)/[^\s"'<>]+"""
    )

    fun redact(input: String): String {
        if (input.isBlank()) return input

        return input
            .replace(authHeaderBearerRegex, "$1$REDACTED")
            .replace(authHeaderBasicRegex, "$1$REDACTED")
            .replace(bearerTokenRegex, "$1$REDACTED")
            .replace(githubTokenRegex, REDACTED_TOKEN)
            .replace(querySecretRegex, "$1$REDACTED")
            .replace(keyValueSecretRegex, "$1$REDACTED")
            .replace(emailRegex, REDACTED_EMAIL)
            .replace(emulatedStoragePathRegex, "/storage/emulated/[REDACTED_PATH]")
            .replace(sdcardPathRegex, "/sdcard/[REDACTED_PATH]")
            .replace(androidDataPathRegex, "/data/[REDACTED_PATH]")
            .replace(desktopHomePathRegex, "/[REDACTED_HOME_PATH]")
    }

    fun redactNullable(input: String?): String? = input?.let(::redact)
}
