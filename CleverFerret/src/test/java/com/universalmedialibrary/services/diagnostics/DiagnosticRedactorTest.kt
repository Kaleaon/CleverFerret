package com.universalmedialibrary.services.diagnostics

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DiagnosticRedactorTest {

    @Test
    fun `redact masks bearer tokens and authorization headers`() {
        val raw = "HTTP 401 Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc.def"
        val redacted = DiagnosticRedactor.redact(raw)

        assertThat(redacted).doesNotContain("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9")
        assertThat(redacted).contains("Authorization: Bearer [REDACTED]")
    }

    @Test
    fun `redact masks standalone bearer tokens and github pats`() {
        val raw = "Token Bearer secretToken12345 and pat ghp_1234567890abcdef1234567890abcdef1234"
        val redacted = DiagnosticRedactor.redact(raw)

        assertThat(redacted).doesNotContain("secretToken12345")
        assertThat(redacted).doesNotContain("ghp_1234567890abcdef1234567890abcdef1234")
        assertThat(redacted).contains("Bearer [REDACTED]")
        assertThat(redacted).contains("[REDACTED_TOKEN]")
    }

    @Test
    fun `redact masks query string api keys and passwords`() {
        val raw = "GET https://api.example.com/books?api_key=MY_SECRET_KEY_99&token=tok_abc123&q=dune"
        val redacted = DiagnosticRedactor.redact(raw)

        assertThat(redacted).doesNotContain("MY_SECRET_KEY_99")
        assertThat(redacted).doesNotContain("tok_abc123")
        assertThat(redacted).contains("api_key=[REDACTED]")
        assertThat(redacted).contains("token=[REDACTED]")
        assertThat(redacted).contains("q=dune")
    }

    @Test
    fun `redact masks key value credentials and emails`() {
        val raw = "Login failed for alice.smith@example.org with password=SuperSecretPass! and apiKey: key_98765"
        val redacted = DiagnosticRedactor.redact(raw)

        assertThat(redacted).doesNotContain("alice.smith@example.org")
        assertThat(redacted).doesNotContain("SuperSecretPass!")
        assertThat(redacted).doesNotContain("key_98765")
        assertThat(redacted).contains("[REDACTED_EMAIL]")
        assertThat(redacted).contains("password=[REDACTED]")
    }

    @Test
    fun `redact masks private local file paths`() {
        val raw = "Failed to open /storage/emulated/0/Books/private_diary.epub and /data/user/0/com.app/files/creds.db"
        val redacted = DiagnosticRedactor.redact(raw)

        assertThat(redacted).doesNotContain("private_diary.epub")
        assertThat(redacted).doesNotContain("creds.db")
        assertThat(redacted).contains("/storage/emulated/[REDACTED_PATH]")
        assertThat(redacted).contains("/data/[REDACTED_PATH]")
    }

    @Test
    fun `redact preserves non-sensitive log content`() {
        val raw = "Playback resumed on ExoPlayer chapter 3 at 00:12:45"
        assertThat(DiagnosticRedactor.redact(raw)).isEqualTo(raw)
    }
}
