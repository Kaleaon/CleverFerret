@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.BuildConfig
import com.universalmedialibrary.ui.components.AppElevation
import com.universalmedialibrary.ui.components.AppSizes
import com.universalmedialibrary.ui.components.AppSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackSettingsScreen(
    onBack: () -> Unit,
    onNavigateToRoute: (String) -> Unit = {},
    isDebugBuild: Boolean = BuildConfig.DEBUG,
    viewModel: FeedbackViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.pendingShareUri) {
        val shareUri = uiState.pendingShareUri ?: return@LaunchedEffect
        launchShareIntent(context, shareUri, "application/zip", "Share diagnostic logs")
        viewModel.consumePendingShare()
    }

    Scaffold(
        topBar = { HelpSupportTopBar(onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(AppSpacing.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.Medium)
        ) {
            QuickSupportActionsCard(
                uiState = uiState,
                onExportLogs = { viewModel.exportDiagnosticLogs(context) },
                onShareExistingBundle = { uri ->
                    launchShareIntent(context, uri, "application/zip", "Share diagnostic logs")
                },
                onReportBug = {
                    val issueUri = Uri.parse(viewModel.buildIssueTrackerUrl())
                    context.startActivity(Intent(Intent.ACTION_VIEW, issueUri))
                }
            )

            HelpFaqSection(
                searchQuery = uiState.searchQuery,
                faqs = uiState.filteredFaqs,
                onSearchQueryChange = viewModel::onSearchQueryChange,
                onNavigateToRoute = onNavigateToRoute
            )

            if (isDebugBuild) {
                HorizontalDivider()
                DebugBugReportSection(
                    activity = activity,
                    uiState = uiState,
                    viewModel = viewModel,
                    onShareSavedReport = { uri ->
                        launchShareIntent(context, uri, "application/json", "Share bug report")
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HelpSupportTopBar(onBack: () -> Unit) {
    TopAppBar(
        title = { Text("Help & Support") },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        }
    )
}

@Composable
private fun QuickSupportActionsCard(
    uiState: FeedbackUiState,
    onExportLogs: () -> Unit,
    onShareExistingBundle: (Uri) -> Unit,
    onReportBug: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(AppSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Text(
                text = "Diagnostics & Bug Reporting",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Version ${uiState.appVersion} • ${uiState.recentErrorCount} recent error breadcrumbs captured",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Export a sanitized ZIP bundle with device info, error breadcrumbs, and redacted app logs.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                enabled = !uiState.isExportingLogs,
                onClick = onExportLogs,
                modifier = Modifier.fillMaxWidth()
            ) {
                ExportLogsButtonContent(isExporting = uiState.isExportingLogs)
            }

            uiState.exportedBundleUri?.let { bundleUri ->
                OutlinedButton(
                    onClick = { onShareExistingBundle(bundleUri) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Share, contentDescription = null)
                    Spacer(modifier = Modifier.width(AppSpacing.Small))
                    Text("Share Last Export")
                }
            }

            OutlinedButton(
                onClick = onReportBug,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Text("Report Bug on GitHub")
            }

            StatusFeedbackMessages(message = uiState.message, error = uiState.error)
        }
    }
}

@Composable
private fun HelpFaqSection(
    searchQuery: String,
    faqs: List<HelpFaqItem>,
    onSearchQueryChange: (String) -> Unit,
    onNavigateToRoute: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)) {
        Text(
            text = "Offline Troubleshooting & FAQ",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text("Search help topics") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (faqs.isEmpty()) {
            Text(
                text = "No matching help topics found. Try searching for podcast, storage, playback, or server.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            faqs.forEach { faq ->
                FaqItemCard(
                    item = faq,
                    onNavigateToRoute = onNavigateToRoute
                )
            }
        }
    }
}

@Composable
private fun FaqItemCard(
    item: HelpFaqItem,
    onNavigateToRoute: (String) -> Unit
) {
    var expanded by remember(item.id) { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(AppSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.Small)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand"
                )
            }

            Text(
                text = item.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (expanded) {
                Spacer(modifier = Modifier.height(AppSpacing.ExtraSmall))
                item.steps.forEachIndexed { index, step ->
                    Text(
                        text = "${index + 1}. $step",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                val route = item.settingsRoute
                val actionLabel = item.settingsActionLabel
                if (route != null && actionLabel != null) {
                    TextButton(onClick = { onNavigateToRoute(route) }) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportLogsButtonContent(isExporting: Boolean) {
    if (isExporting) {
        CircularProgressIndicator(
            modifier = Modifier.size(AppSizes.IconSmall),
            strokeWidth = AppElevation.Small
        )
    } else {
        Icon(Icons.Default.FileDownload, contentDescription = null)
    }
    Spacer(modifier = Modifier.width(AppSpacing.Small))
    Text(if (isExporting) "Exporting Logs…" else "Export Logs")
}

@Composable
private fun DebugBugReportSection(
    activity: Activity?,
    uiState: FeedbackUiState,
    viewModel: FeedbackViewModel,
    onShareSavedReport: (Uri) -> Unit
) {
    var description by remember { mutableStateOf("") }
    var includeScreenshot by remember { mutableStateOf(true) }
    var includeLogs by remember { mutableStateOf(true) }
    var githubToken by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)) {
        Text(
            text = "Developer Bug Reporter (Debug Builds Only)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("What went wrong?") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        DebugReportOptionsRow(
            includeScreenshot = includeScreenshot,
            includeLogs = includeLogs,
            onIncludeScreenshotChange = { includeScreenshot = it },
            onIncludeLogsChange = { includeLogs = it }
        )
        Button(
            enabled = activity != null && !uiState.isBusy && description.isNotBlank(),
            onClick = {
                activity?.let { viewModel.createAndSaveReport(it, description, includeScreenshot, includeLogs) }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.BugReport, contentDescription = null)
            Spacer(modifier = Modifier.width(AppSpacing.Small))
            Text(if (uiState.isBusy) "Working…" else "Save debug bug report")
        }
        uiState.savedReportUri?.let { uri ->
            OutlinedButton(onClick = { onShareSavedReport(uri) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Share, contentDescription = null)
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Text("Share saved debug report")
            }
        }
        DebugGitHubAutoSubmitControls(
            githubToken = githubToken,
            onTokenChange = { githubToken = it },
            enabled = activity != null && !uiState.isBusy && description.isNotBlank() && githubToken.isNotBlank(),
            onSubmit = {
                val token = githubToken
                githubToken = ""
                activity?.let {
                    viewModel.createAndSubmitToGitHub(it, description, includeScreenshot, includeLogs, token)
                }
            }
        )
    }
}

@Composable
private fun DebugReportOptionsRow(
    includeScreenshot: Boolean,
    includeLogs: Boolean,
    onIncludeScreenshotChange: (Boolean) -> Unit,
    onIncludeLogsChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = includeScreenshot, onCheckedChange = onIncludeScreenshotChange)
        Spacer(modifier = Modifier.width(AppSpacing.Small))
        Text("Include screenshot")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = includeLogs, onCheckedChange = onIncludeLogsChange)
        Spacer(modifier = Modifier.width(AppSpacing.Small))
        Text("Include logs")
    }
}

@Composable
private fun DebugGitHubAutoSubmitControls(
    githubToken: String,
    onTokenChange: (String) -> Unit,
    enabled: Boolean,
    onSubmit: () -> Unit
) {
    OutlinedTextField(
        value = githubToken,
        onValueChange = onTokenChange,
        label = { Text("GitHub token (optional, to auto-create issue)") },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
    Button(enabled = enabled, onClick = onSubmit, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Public, contentDescription = null)
        Spacer(modifier = Modifier.width(AppSpacing.Small))
        Text("Create GitHub issue")
    }
}

@Composable
private fun StatusFeedbackMessages(message: String?, error: String?) {
    message?.let { msg ->
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
    error?.let { err ->
        Text(
            text = err,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

private fun launchShareIntent(
    context: Context,
    uri: Uri,
    mimeType: String,
    chooserTitle: String
) {
    val share = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share, chooserTitle))
}
