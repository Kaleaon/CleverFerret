package com.universalmedialibrary.services.diagnostics

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.debug.DebugCrashReporter
import com.universalmedialibrary.debug.DebugReportingService
import com.universalmedialibrary.services.debug.DebugBugReportService
import com.universalmedialibrary.utils.ErrorLogger
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticExportServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var reportsDir: File
    private lateinit var service: DiagnosticExportService
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        reportsDir = tempFolder.newFolder("debug_reports")
        service = DiagnosticExportService(
            reportsDirProvider = { reportsDir },
            packageNameProvider = { "com.universalmedialibrary" },
            logCollector = {
                """
                12-13 10:00:00.000 I/CleverFerret: Sync started for user@example.com
                12-13 10:00:01.000 E/CleverFerret: Auth failed Authorization: Bearer secret_jwt_token_123
                12-13 10:00:02.000 W/CleverFerret: Missing file /storage/emulated/0/Books/secret.epub
                12-13 10:00:03.000 E/CleverFerret: Request failed https://api.test/v1?api_key=KEY_XYZ_789
                """.trimIndent()
            },
            ioDispatcher = testDispatcher
        )
    }

    @After
    fun tearDown() {
        ErrorLogger.initialize(null)
    }

    @Test
    fun `ring buffer caps stored breadcrumbs at 50 items`() {
        repeat(65) { index ->
            service.recordError("TestTag", "Error #$index")
        }

        val breadcrumbs = service.getRecentBreadcrumbs()
        assertThat(breadcrumbs).hasSize(DiagnosticExportService.MAX_ERROR_BREADCRUMBS)
        assertThat(breadcrumbs.first().message).isEqualTo("Error #15")
        assertThat(breadcrumbs.last().message).isEqualTo("Error #64")
    }

    @Test
    fun `recordError truncates long stack traces and ignores CancellationException`() {
        service.recordError("TestTag", "Cancelled", CancellationException("cancelled"))
        assertThat(service.getRecentBreadcrumbs()).isEmpty()

        val deepException = RuntimeException("Deep failure")
        deepException.stackTrace = Array(60) { i ->
            StackTraceElement("com.example.Class$i", "method$i", "Class$i.kt", i + 1)
        }
        service.recordError("TestTag", "Crash with secret api_key=abc12345", deepException)

        val entry = service.getRecentBreadcrumbs().single()
        assertThat(entry.message).doesNotContain("abc12345")
        assertThat(entry.stackTrace).isNotNull()
        assertThat(entry.stackTrace).contains("... (truncated)")
        assertThat(entry.stackTrace!!.lines().size).isAtMost(DiagnosticExportService.MAX_STACK_TRACE_LINES + 1)
    }

    @Test
    fun `ErrorLogger forwards sanitized errors into DiagnosticExportService even when debug reporting is disabled`() {
        val debugReportingService = mockk<DebugReportingService>(relaxed = true)
        val debugBugReportService = mockk<DebugBugReportService>(relaxed = true)
        every { debugBugReportService.isAvailable() } returns false

        val crashReporter = DebugCrashReporter(
            debugReportingService = debugReportingService,
            debugBugReportService = debugBugReportService,
            diagnosticExportService = service
        )
        ErrorLogger.initialize(crashReporter)

        ErrorLogger.logError(
            tag = "Playback",
            message = "Failed to load /storage/emulated/0/Audio/book.mp3 with Bearer my_token_999",
            throwable = IllegalStateException("Decoder failed for alice@example.com")
        )
        ErrorLogger.logError(
            tag = "Sync",
            message = "Sync rejected api_key=super_secret_key"
        )

        val breadcrumbs = service.getRecentBreadcrumbs()
        assertThat(breadcrumbs).hasSize(2)
        assertThat(breadcrumbs[0].message).doesNotContain("book.mp3")
        assertThat(breadcrumbs[0].message).doesNotContain("my_token_999")
        assertThat(breadcrumbs[0].stackTrace).doesNotContain("alice@example.com")
        assertThat(breadcrumbs[1].message).doesNotContain("super_secret_key")
        assertThat(breadcrumbs[1].message).contains("api_key=[REDACTED]")
    }

    @Test
    fun `exportDiagnosticBundle creates redacted ZIP with metadata, breadcrumbs, and logs`() = runTest {
        service.recordError(
            "PodcastSync",
            "Sync error https://feeds.example.com/rss?token=feed_secret_42",
            RuntimeException("Timeout for bob@example.org")
        )

        val result = service.exportDiagnosticBundle(userNote = "Password was password=letmein123")
        assertThat(result.isSuccess).isTrue()

        val zipFile = result.getOrThrow()
        assertThat(zipFile.exists()).isTrue()
        assertThat(zipFile.parentFile).isEqualTo(reportsDir)

        ZipFile(zipFile).use { zip ->
            val entryNames = zip.entries().toList().map { it.name }
            assertThat(entryNames).containsAtLeast(
                "summary.txt",
                "device_info.json",
                "error_breadcrumbs.json",
                "app_logs.txt"
            )

            val allText = entryNames.joinToString("\n") { name ->
                zip.getInputStream(zip.getEntry(name)).bufferedReader().readText()
            }

            assertThat(allText).doesNotContain("secret_jwt_token_123")
            assertThat(allText).doesNotContain("KEY_XYZ_789")
            assertThat(allText).doesNotContain("feed_secret_42")
            assertThat(allText).doesNotContain("user@example.com")
            assertThat(allText).doesNotContain("bob@example.org")
            assertThat(allText).doesNotContain("secret.epub")
            assertThat(allText).doesNotContain("letmein123")
            assertThat(allText).contains("[REDACTED]")
            assertThat(allText).contains("[REDACTED_EMAIL]")
            assertThat(allText).contains("/storage/emulated/[REDACTED_PATH]")
        }
    }

    @Test
    fun `pruneOldExports keeps at most MAX_STORED_EXPORTS files`() {
        repeat(8) { index ->
            val file = File(reportsDir, "cleverferret_diagnostics_${1000L + index}.zip")
            file.writeText("zip-$index")
            file.setLastModified(1000L + index * 100L)
        }

        service.pruneOldExports(reportsDir)

        val remaining = reportsDir.listFiles()?.map { it.name } ?: emptyList()
        assertThat(remaining).hasSize(DiagnosticExportService.MAX_STORED_EXPORTS)
        assertThat(remaining).doesNotContain("cleverferret_diagnostics_1000.zip")
        assertThat(remaining).doesNotContain("cleverferret_diagnostics_1001.zip")
        assertThat(remaining).doesNotContain("cleverferret_diagnostics_1002.zip")
        assertThat(remaining).contains("cleverferret_diagnostics_1007.zip")
    }

    @Test
    fun `buildGitHubIssueUrl pre-fills device info and redacts sensitive description`() {
        val url = service.buildGitHubIssueUrl("Crash with Bearer secret_token_abc")

        assertThat(url).startsWith("https://github.com/Kaleaon/CleverFerret/issues/new?body=")
        assertThat(url).doesNotContain("secret_token_abc")
        assertThat(url).contains("App+Version")
    }
}
