package com.universalmedialibrary.ui.settings

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.BuildConfig
import com.universalmedialibrary.services.debug.DebugBugReportService
import com.universalmedialibrary.services.diagnostics.DiagnosticExportService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedbackUiState(
    val isBusy: Boolean = false,
    val isExportingLogs: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val savedReportUri: Uri? = null,
    val exportedBundleUri: Uri? = null,
    val pendingShareUri: Uri? = null,
    val searchQuery: String = "",
    val filteredFaqs: List<HelpFaqItem> = HelpFaqCatalog.items,
    val recentErrorCount: Int = 0,
    val appVersion: String = BuildConfig.VERSION_NAME
)

@HiltViewModel
class FeedbackViewModel @Inject constructor(
    private val bugReportService: DebugBugReportService,
    private val diagnosticExportService: DiagnosticExportService
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        FeedbackUiState(
            recentErrorCount = diagnosticExportService.getRecentErrorCount()
        )
    )
    val uiState: StateFlow<FeedbackUiState> = _uiState.asStateFlow()

    fun onSearchQueryChange(query: String) {
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredFaqs = HelpFaqCatalog.filter(query)
            )
        }
    }

    fun exportDiagnosticLogs(context: Context, userNote: String? = null) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExportingLogs = true,
                    message = null,
                    error = null
                )
            }
            try {
                val bundleFile = diagnosticExportService.exportDiagnosticBundle(userNote).getOrThrow()
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    bundleFile
                )
                _uiState.update {
                    it.copy(
                        isExportingLogs = false,
                        message = "Exported sanitized logs: ${bundleFile.name}",
                        exportedBundleUri = uri,
                        pendingShareUri = uri,
                        recentErrorCount = diagnosticExportService.getRecentErrorCount()
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExportingLogs = false,
                        error = e.message ?: "Failed to export diagnostic logs"
                    )
                }
            }
        }
    }

    fun consumePendingShare() {
        _uiState.update { it.copy(pendingShareUri = null) }
    }

    fun buildIssueTrackerUrl(description: String = ""): String {
        return diagnosticExportService.buildGitHubIssueUrl(description)
    }

    fun createAndSaveReport(
        activity: Activity,
        description: String,
        includeScreenshot: Boolean,
        includeLogs: Boolean
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, message = null, error = null) }
            try {
                val report = bugReportService.createBugReport(
                    activity = activity,
                    userDescription = description,
                    includeScreenshot = includeScreenshot,
                    includeLogs = includeLogs
                )
                val file = bugReportService.saveLocally(report).getOrThrow()
                val uri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    file
                )
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        message = "Saved report: ${file.name}",
                        savedReportUri = uri
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        error = e.message ?: "Failed to create report"
                    )
                }
            }
        }
    }

    fun createAndSubmitToGitHub(
        activity: Activity,
        description: String,
        includeScreenshot: Boolean,
        includeLogs: Boolean,
        githubToken: String
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, message = null, error = null) }
            try {
                val report = bugReportService.createBugReport(
                    activity = activity,
                    userDescription = description,
                    includeScreenshot = includeScreenshot,
                    includeLogs = includeLogs
                )
                val issueUrl = bugReportService.submitToGitHub(report, githubToken).getOrThrow()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        message = "Created issue: $issueUrl"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        error = e.message ?: "Failed to create issue"
                    )
                }
            }
        }
    }
}
