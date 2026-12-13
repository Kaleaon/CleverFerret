package com.universalmedialibrary.services.diagnostics

import android.content.Context
import android.os.Build
import com.universalmedialibrary.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Production diagnostic collection and sanitized export service.
 *
 * Runs in both debug and release builds, keeping a bounded in-memory ring buffer
 * of sanitized error breadcrumbs and packaging redacted diagnostic ZIP bundles
 * inside `filesDir/debug_reports/` for sharing via FileProvider.
 */
@Singleton
class DiagnosticExportService internal constructor(
    private val reportsDirProvider: () -> File,
    private val packageNameProvider: () -> String,
    private val logCollector: () -> String,
    private val ioDispatcher: CoroutineDispatcher
) {

    @Inject
    constructor(
        @ApplicationContext context: Context
    ) : this(
        reportsDirProvider = { File(context.filesDir, REPORTS_DIR_NAME) },
        packageNameProvider = { context.packageName },
        logCollector = { collectAppLogcat(context.packageName) },
        ioDispatcher = Dispatchers.IO
    )

    companion object {
        private const val REPORTS_DIR_NAME = "debug_reports"
        private const val EXPORT_FILE_PREFIX = "cleverferret_diagnostics_"
        private const val EXPORT_FILE_SUFFIX = ".zip"
        private const val REPO_ISSUES_NEW_URL = "https://github.com/Kaleaon/CleverFerret/issues/new"
        const val MAX_ERROR_BREADCRUMBS = 50
        const val MAX_STACK_TRACE_LINES = 20
        const val MAX_STACK_TRACE_CHARS = 2000
        const val MAX_LOG_LINES = 500
        const val MAX_STORED_EXPORTS = 5
        private const val BYTES_PER_MB = 1024L * 1024L

        private fun collectAppLogcat(packageName: String): String {
            return try {
                val process = Runtime.getRuntime().exec(
                    arrayOf("logcat", "-d", "-t", MAX_LOG_LINES.toString(), "-v", "threadtime")
                )
                val rawLogs = process.inputStream.bufferedReader().use { it.readText() }
                process.destroy()
                rawLogs.lines()
                    .filter { it.contains(packageName) || it.contains("CleverFerret") }
                    .takeLast(MAX_LOG_LINES)
                    .joinToString("\n")
            } catch (e: IOException) {
                "Logcat unavailable: ${e.message ?: "I/O error"}"
            } catch (e: SecurityException) {
                "Logcat unavailable: ${e.message ?: "permission denied"}"
            }
        }
    }

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val breadcrumbLock = Any()
    private val errorBreadcrumbs = ArrayDeque<DiagnosticErrorBreadcrumb>(MAX_ERROR_BREADCRUMBS)

    /**
     * Records a sanitized error breadcrumb into the bounded ring buffer.
     * Safe to call in both debug and release builds.
     */
    fun recordError(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable is CancellationException) return

        val sanitizedTag = DiagnosticRedactor.redact(tag.ifBlank { "CleverFerret" })
        val sanitizedMessage = DiagnosticRedactor.redact(
            message.ifBlank { throwable?.message ?: "Unknown error" }
        )
        val sanitizedStack = throwable?.let { formatAndTruncateStackTrace(it) }

        val entry = DiagnosticErrorBreadcrumb(
            timestamp = System.currentTimeMillis(),
            tag = sanitizedTag,
            message = sanitizedMessage,
            exceptionType = throwable?.javaClass?.simpleName,
            stackTrace = sanitizedStack
        )

        synchronized(breadcrumbLock) {
            while (errorBreadcrumbs.size >= MAX_ERROR_BREADCRUMBS) {
                errorBreadcrumbs.removeFirst()
            }
            errorBreadcrumbs.addLast(entry)
        }
    }

    fun getRecentBreadcrumbs(): List<DiagnosticErrorBreadcrumb> {
        return synchronized(breadcrumbLock) {
            errorBreadcrumbs.toList()
        }
    }

    fun getRecentErrorCount(): Int {
        return synchronized(breadcrumbLock) {
            errorBreadcrumbs.size
        }
    }

    fun clearBreadcrumbs() {
        synchronized(breadcrumbLock) {
            errorBreadcrumbs.clear()
        }
    }

    fun collectDeviceMetadata(): DiagnosticDeviceMetadata {
        val reportsDir = reportsDirProvider()
        val freeStorageMb = try {
            val target = if (reportsDir.exists()) reportsDir else reportsDir.parentFile ?: reportsDir
            target.freeSpace / BYTES_PER_MB
        } catch (_: SecurityException) {
            -1L
        }
        val runtime = Runtime.getRuntime()
        val availableMemoryMb = (runtime.freeMemory() + runtime.maxMemory() - runtime.totalMemory()) / BYTES_PER_MB
        val totalMemoryMb = runtime.maxMemory() / BYTES_PER_MB

        return DiagnosticDeviceMetadata(
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            buildType = if (BuildConfig.DEBUG) "debug" else "release",
            packageName = packageNameProvider(),
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            apiLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER ?: "unknown",
            model = Build.MODEL ?: "unknown",
            device = Build.DEVICE ?: "unknown",
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            availableMemoryMb = availableMemoryMb,
            totalMemoryMb = totalMemoryMb,
            freeStorageMb = freeStorageMb
        )
    }

    /**
     * Collects device metadata, recent error breadcrumbs, and redacted app logs,
     * packages them into a ZIP bundle in `filesDir/debug_reports/`, and prunes old exports.
     */
    suspend fun exportDiagnosticBundle(userNote: String? = null): Result<File> = withContext(ioDispatcher) {
        try {
            val reportsDir = reportsDirProvider()
            if (!reportsDir.exists()) {
                reportsDir.mkdirs()
            }

            val timestamp = System.currentTimeMillis()
            val formattedDate = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date(timestamp))
            val deviceMetadata = collectDeviceMetadata()
            val breadcrumbs = getRecentBreadcrumbs()
            val sanitizedLogs = DiagnosticRedactor.redact(logCollector())
            val sanitizedNote = DiagnosticRedactor.redactNullable(userNote?.trim()?.takeIf { it.isNotEmpty() })

            val zipFile = File(reportsDir, "$EXPORT_FILE_PREFIX$timestamp$EXPORT_FILE_SUFFIX")
            val payload = DiagnosticBundlePayload(
                formattedDate = formattedDate,
                deviceMetadata = deviceMetadata,
                breadcrumbs = breadcrumbs,
                sanitizedLogs = sanitizedLogs,
                sanitizedNote = sanitizedNote
            )
            writeDiagnosticZip(zipFile, payload)

            pruneOldExports(reportsDir)
            Result.success(zipFile)
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: SecurityException) {
            Result.failure(e)
        } catch (e: IllegalStateException) {
            Result.failure(e)
        }
    }

    /**
     * Builds a GitHub Issues URL with pre-filled device metadata for release users.
     */
    fun buildGitHubIssueUrl(description: String = ""): String {
        val device = collectDeviceMetadata()
        val sanitizedDesc = DiagnosticRedactor.redact(description.trim())
        val body = buildString {
            appendLine("## Issue Description")
            appendLine(sanitizedDesc.ifBlank { "<!-- Describe what happened and steps to reproduce -->" })
            appendLine()
            appendLine("## Device & App Info")
            appendLine("- **App Version:** ${device.appVersion} (${device.appVersionCode})")
            appendLine("- **Build Type:** ${device.buildType}")
            appendLine("- **Android:** ${device.androidVersion} (API ${device.apiLevel})")
            appendLine("- **Device:** ${device.manufacturer} ${device.model} (${device.device})")
            appendLine("- **Recent Error Breadcrumbs:** ${getRecentErrorCount()}")
            appendLine()
            appendLine("## Diagnostic Logs")
            appendLine("<!-- Attach the exported diagnostic ZIP from Help & Support > Export Logs if applicable -->")
        }
        val encodedBody = URLEncoder.encode(body, StandardCharsets.UTF_8.name())
        return "$REPO_ISSUES_NEW_URL?body=$encodedBody"
    }

    private fun writeDiagnosticZip(
        targetFile: File,
        payload: DiagnosticBundlePayload
    ) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetFile))).use { zipOut ->
            writeZipEntry(
                zipOut,
                "summary.txt",
                buildSummaryText(
                    payload.formattedDate,
                    payload.deviceMetadata,
                    payload.breadcrumbs.size,
                    payload.sanitizedNote
                )
            )
            writeZipEntry(
                zipOut,
                "device_info.json",
                json.encodeToString(payload.deviceMetadata)
            )
            writeZipEntry(
                zipOut,
                "error_breadcrumbs.json",
                json.encodeToString(payload.breadcrumbs)
            )
            writeZipEntry(
                zipOut,
                "app_logs.txt",
                payload.sanitizedLogs.ifBlank { "No recent application logs captured." }
            )
        }
    }

    private fun writeZipEntry(zipOut: ZipOutputStream, entryName: String, content: String) {
        zipOut.putNextEntry(ZipEntry(entryName))
        zipOut.write(content.toByteArray(StandardCharsets.UTF_8))
        zipOut.closeEntry()
    }

    private fun buildSummaryText(
        formattedDate: String,
        device: DiagnosticDeviceMetadata,
        breadcrumbCount: Int,
        sanitizedNote: String?
    ): String = buildString {
        appendLine("CleverFerret Sanitized Diagnostic Bundle")
        appendLine("Generated: $formattedDate")
        appendLine("App Version: ${device.appVersion} (code ${device.appVersionCode}, ${device.buildType})")
        appendLine("Device: ${device.manufacturer} ${device.model} (Android ${device.androidVersion}, API ${device.apiLevel})")
        appendLine("Memory: ${device.availableMemoryMb}MB free / ${device.totalMemoryMb}MB max")
        appendLine("Free Storage: ${device.freeStorageMb}MB")
        appendLine("Captured Error Breadcrumbs: $breadcrumbCount")
        if (!sanitizedNote.isNullOrBlank()) {
            appendLine()
            appendLine("User Note:")
            appendLine(sanitizedNote)
        }
    }

    internal fun pruneOldExports(reportsDir: File, maxToKeep: Int = MAX_STORED_EXPORTS) {
        val exportFiles = reportsDir.listFiles { file ->
            file.isFile && file.name.startsWith(EXPORT_FILE_PREFIX) && file.name.endsWith(EXPORT_FILE_SUFFIX)
        } ?: return

        if (exportFiles.size <= maxToKeep) return

        exportFiles
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .drop(maxToKeep)
            .forEach { oldFile -> oldFile.delete() }
    }

    private fun formatAndTruncateStackTrace(throwable: Throwable): String {
        val redacted = DiagnosticRedactor.redact(throwable.stackTraceToString())
        val lines = redacted.lines()
        val lineCapped = if (lines.size > MAX_STACK_TRACE_LINES) {
            lines.take(MAX_STACK_TRACE_LINES).joinToString("\n") + "\n... (truncated)"
        } else {
            redacted
        }
        return if (lineCapped.length > MAX_STACK_TRACE_CHARS) {
            lineCapped.take(MAX_STACK_TRACE_CHARS) + "... (truncated)"
        } else {
            lineCapped
        }
    }

    private data class DiagnosticBundlePayload(
        val formattedDate: String,
        val deviceMetadata: DiagnosticDeviceMetadata,
        val breadcrumbs: List<DiagnosticErrorBreadcrumb>,
        val sanitizedLogs: String,
        val sanitizedNote: String?
    )
}

@Serializable
data class DiagnosticErrorBreadcrumb(
    val timestamp: Long,
    val tag: String,
    val message: String,
    val exceptionType: String? = null,
    val stackTrace: String? = null
)

@Serializable
data class DiagnosticDeviceMetadata(
    val appVersion: String,
    val appVersionCode: Int,
    val buildType: String,
    val packageName: String,
    val androidVersion: String,
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    val device: String,
    val supportedAbis: List<String>,
    val availableMemoryMb: Long,
    val totalMemoryMb: Long,
    val freeStorageMb: Long
)
