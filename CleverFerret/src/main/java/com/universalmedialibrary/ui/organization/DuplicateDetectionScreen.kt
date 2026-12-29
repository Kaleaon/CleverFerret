package com.universalmedialibrary.ui.organization

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.duplicates.DuplicateGroup
import com.universalmedialibrary.ui.components.ConfirmationDialog
import com.universalmedialibrary.ui.components.UserFeedbackMessage
import com.universalmedialibrary.ui.components.UserFeedbackSeverity
import com.universalmedialibrary.ui.components.UserFeedbackSnackbarHost
import com.universalmedialibrary.ui.components.showUserFeedback
import com.universalmedialibrary.ui.icons.PhosphorIcons
import com.universalmedialibrary.utils.formatFileSize

private const val FINGERPRINT_PREVIEW_LENGTH = 12

private sealed interface PendingDuplicateAction {
    data class DeleteSingle(val item: MediaItem, val group: DuplicateGroup) : PendingDuplicateAction
    data class KeepOnlyThis(
        val keepItem: MediaItem,
        val groupIndex: Int,
        val group: DuplicateGroup
    ) : PendingDuplicateAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicateDetectionScreen(
    viewModel: OrganizationViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit
) {
    val duplicateGroups by viewModel.duplicateGroups.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val threshold by viewModel.duplicateThreshold.collectAsStateWithLifecycle()
    val pendingDeletion by viewModel.pendingDuplicateDeletion.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showThresholdDialog by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<PendingDuplicateAction?>(null) }

    LaunchedEffect(pendingDeletion?.token) {
        val current = pendingDeletion ?: return@LaunchedEffect
        val result = snackbarHostState.showUserFeedback(
            UserFeedbackMessage(
                title = "Deleted duplicate",
                body = current.item.title,
                severity = UserFeedbackSeverity.INFO,
                actionLabel = "Undo"
            )
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoPendingDuplicateDeletion(current.token)
        } else {
            viewModel.commitPendingDuplicateDeletion(current.token)
        }
    }
    Scaffold(
        snackbarHost = {
            UserFeedbackSnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            TopAppBar(
                title = { 
                    Column {
                        Text("Duplicate Detection")
                        if (duplicateGroups.isNotEmpty()) {
                            Text(
                                "${duplicateGroups.size} duplicate groups found",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            viewModel.flushPendingDuplicateDeletion()
                            onNavigateBack()
                        }
                    ) {
                        Icon(PhosphorIcons.ArrowLeft, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showThresholdDialog = true }) {
                        Icon(Icons.Default.Settings, "Adjust Threshold")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                isScanning -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(16.dp))
                        Text("Scanning for duplicates...")
                    }
                }
                
                duplicateGroups.isEmpty() -> {
                    EmptyState(
                        onScanClick = { viewModel.scanForDuplicates() }
                    )
                }
                else -> {
                    DuplicateList(
                        duplicateGroups = duplicateGroups,
                        onDeleteBook = { item, group ->
                            pendingAction = PendingDuplicateAction.DeleteSingle(item, group)
                        },
                        onKeepBook = { item, groupIndex, group ->
                            pendingAction = PendingDuplicateAction.KeepOnlyThis(item, groupIndex, group)
                        }
                    )
                }
            }
        }
    }

    if (showThresholdDialog) {
        ThresholdDialog(
            currentThreshold = threshold,
            onDismiss = { showThresholdDialog = false },
            onConfirm = { newThreshold ->
                viewModel.setThreshold(newThreshold)
                viewModel.scanForDuplicates()
                showThresholdDialog = false
            }
        )
    }

    when (val action = pendingAction) {
        is PendingDuplicateAction.DeleteSingle -> {
            val matchReasons = buildMatchReasons(action.group, action.item)
            ConfirmationDialog(
                title = "Delete duplicate item?",
                message = "Remove \"${action.item.title}\" from your library?",
                confirmLabel = "Delete",
                dismissLabel = "Cancel",
                impactDetails = listOf(
                    "1 item will be deleted",
                    "File size: ${formatFileSize(action.item.fileSize)}",
                    "Match basis: ${matchReasons.joinToString(" • ")}"
                ),
                onConfirm = {
                    viewModel.stageDeleteMediaItem(action.item)
                    pendingAction = null
                },
                onDismiss = { pendingAction = null }
            )
        }
        is PendingDuplicateAction.KeepOnlyThis -> {
            val deleteCount = (action.group.items.size - 1).coerceAtLeast(0)
            val itemWord = if (deleteCount == 1) "item" else "items"
            ConfirmationDialog(
                title = "Keep only this copy?",
                message = "Keep \"${action.keepItem.title}\" and delete $deleteCount other duplicate $itemWord?",
                confirmLabel = "Delete $deleteCount $itemWord",
                dismissLabel = "Cancel",
                impactDetails = listOf(
                    "$deleteCount $itemWord will be deleted",
                    "Keeping: ${action.keepItem.title}",
                    "Reclaimable space: ${formatFileSize(action.group.wastedSpace)}"
                ),
                onConfirm = {
                    viewModel.keepOneDeleteOthers(action.keepItem.itemId.toString(), action.groupIndex)
                    pendingAction = null
                },
                onDismiss = { pendingAction = null }
            )
        }
        null -> Unit
    }
}

@Composable
private fun EmptyState(
    onScanClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.ContentCopy,
            contentDescription = "Media image",
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(Modifier.height(16.dp))
        
        Text(
            "No scan performed yet",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(Modifier.height(8.dp))
        
        Text(
            "Scan your library to find duplicate books",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(Modifier.height(24.dp))
        
        Button(onClick = onScanClick) {
            Icon(PhosphorIcons.MagnifyingGlass, "Scan")
            Spacer(Modifier.width(8.dp))
            Text("Scan for Duplicates")
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DuplicateList(
    duplicateGroups: List<DuplicateGroup>,
    onDeleteBook: (MediaItem, DuplicateGroup) -> Unit,
    onKeepBook: (MediaItem, Int, DuplicateGroup) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(
            items = duplicateGroups.withIndex().toList(),
            key = { it.index }
        ) { (index, group) ->
            DuplicateGroupCard(
                group = group,
                groupIndex = index,
                onDeleteBook = { item -> onDeleteBook(item, group) },
                onKeepBook = { item -> onKeepBook(item, index, group) }
            )
        }
    }
}

@Suppress("FunctionNaming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DuplicateGroupCard(
    group: DuplicateGroup,
    groupIndex: Int,
    onDeleteBook: (MediaItem) -> Unit,
    onKeepBook: (MediaItem) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    
    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Duplicate Group ${groupIndex + 1}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        "${group.items.size} copies • ${formatFileSize(group.wastedSpace)} wasted",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        if (expanded) "Collapse" else "Expand"
                    )
                }
            }
            
            if (expanded) {
                Spacer(Modifier.height(16.dp))
                
                group.items.forEachIndexed { index, item ->
                    DuplicateBookItem(
                        item = item,
                        similarity = group.similarity,
                        reasons = buildMatchReasons(group, item),
                        onDelete = { onDeleteBook(item) },
                        onKeep = { onKeepBook(item) }
                    )
                    
                    if (index != group.items.lastIndex) {
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicateBookItem(
    item: MediaItem,
    similarity: Float,
    reasons: List<String>,
    onDelete: () -> Unit,
    onKeep: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Cover
        Card(
            modifier = Modifier.size(60.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            if (item.thumbnailPath != null) {
                AsyncImage(
                    
                    model = item.thumbnailPath,
                    contentDescription = "Cover",
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Book,
                        contentDescription = "Media image",
                        modifier = Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            
            if (item.author != null) {
                Text(
                    item.author!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            
            Text(
                "${(similarity * 100).toInt()}% match • ${reasons.joinToString(" • ")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                OutlinedButton(
                    onClick = onKeep,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Keep Only This")
                }
                
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Default.Delete, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Delete")
                }
            }
        }
    }
}

private fun buildMatchReasons(group: DuplicateGroup, item: MediaItem): List<String> {
    val reasons = mutableListOf(group.matchType)
    val fp = group.fingerprint
    if (fp.isNotBlank() && fp != item.filePath) {
        val preview = if (fp.length > FINGERPRINT_PREVIEW_LENGTH) {
            "${fp.take(FINGERPRINT_PREVIEW_LENGTH)}…"
        } else {
            fp
        }
        reasons.add("ID: $preview")
    }
    if (item.fileSize > 0L) {
        reasons.add(formatFileSize(item.fileSize))
    }
    if (item.fileExtension.isNotBlank()) {
        reasons.add(item.fileExtension.uppercase())
    }
    return reasons
}

@Composable
private fun ThresholdDialog(
    currentThreshold: Float,
    onDismiss: () -> Unit,
    onConfirm: (Float) -> Unit
) {
    var threshold by remember { mutableStateOf(currentThreshold) }
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Similarity Threshold") },
        text = {
            Column {
                Text(
                    "Adjust how similar books must be to be considered duplicates",
                    style = MaterialTheme.typography.bodyMedium
                )
                
                Spacer(Modifier.height(16.dp))
                
                Text(
                    "${(threshold * 100).toInt()}% similar",
                    style = MaterialTheme.typography.labelLarge
                )
                
                Slider(
                    value = threshold,
                    onValueChange = { threshold = it },
                    valueRange = 0.5f..1.0f,
                    steps = 9
                )
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("More results", style = MaterialTheme.typography.labelSmall)
                    Text("More accurate", style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(threshold) }) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}


