package com.universalmedialibrary.debug

import com.universalmedialibrary.services.debug.DebugBugReportService
import com.universalmedialibrary.services.diagnostics.DiagnosticExportService
import com.universalmedialibrary.utils.CrashReporter
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges [CrashReporter] calls to debug diagnostics, bug report capture hooks,
 * and the production [DiagnosticExportService] breadcrumb buffer.
 */
@Singleton
class DebugCrashReporter @Inject constructor(
    private val debugReportingService: DebugReportingService,
    private val debugBugReportService: DebugBugReportService,
    private val diagnosticExportService: DiagnosticExportService
) : CrashReporter {

    override fun recordException(throwable: Throwable, message: String?) {
        if (throwable is CancellationException) return

        val safeMessage = message ?: throwable.message ?: "Unknown error"
        debugReportingService.logError("CrashReporter", safeMessage, throwable)
        debugBugReportService.logError("CrashReporter", safeMessage, throwable)
        diagnosticExportService.recordError("CrashReporter", safeMessage, throwable)
    }

    override fun recordError(tag: String, message: String) {
        diagnosticExportService.recordError(tag, message, null)
    }

    override fun setUserId(userId: String) = Unit

    override fun setCustomKey(key: String, value: String) = Unit
}
