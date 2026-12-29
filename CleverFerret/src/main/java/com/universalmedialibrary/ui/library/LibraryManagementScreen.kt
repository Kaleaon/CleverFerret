package com.universalmedialibrary.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.services.MediaScannerService
import com.universalmedialibrary.ui.components.media.*
import com.universalmedialibrary.ui.modern.theme.CFTokens
import com.universalmedialibrary.ui.modern.theme.LocalCFTokens
import androidx.compose.ui.text.style.TextOverflow

/**
 * Main screen for managing media libraries
 * Shows list of existing libraries and provides access to create/import functionality
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryManagementScreen(
    onNavigateBack: () -> Unit = {},
    onNavigateToLibrary: (Long) -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    viewModel: LibraryManagementViewModel = hiltViewModel()
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    val libraries by viewModel.libraries.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val libraryItemCounts by viewModel.libraryItemCounts.collectAsStateWithLifecycle()
    val bulkMetadataTask by viewModel.bulkMetadataTask.collectAsStateWithLifecycle()
    val bulkThumbnailTask by viewModel.bulkThumbnailTask.collectAsStateWithLifecycle()
    val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "CleverFerret",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                onClick = {
                                    showMenu = false
                                    onNavigateToSettings()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Settings, contentDescription = "Settings")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Refresh All Metadata") },
                                onClick = {
                                    showMenu = false
                                    viewModel.refreshAllMetadata()
                                },
                                enabled = bulkMetadataTask?.status != LibraryBackgroundTaskStatus.RUNNING,
                                leadingIcon = {
                                    Icon(Icons.Default.CloudDownload, contentDescription = "Refresh metadata")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Regenerate Thumbnails") },
                                onClick = {
                                    showMenu = false
                                    viewModel.regenerateAllThumbnails()
                                },
                                enabled = bulkThumbnailTask?.status != LibraryBackgroundTaskStatus.RUNNING,
                                leadingIcon = {
                                    Icon(Icons.Default.Refresh, contentDescription = "Regenerate thumbnails")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Import Calibre Library") },
                                onClick = {
                                    showMenu = false
                                    showImportDialog = true
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Add, contentDescription = "Add")
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.Add, contentDescription = "Create Library")
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            bulkMetadataTask?.let { task ->
                LibraryBackgroundTaskCard(
                    task = task,
                    onDismiss = { viewModel.clearBulkTask(LibraryBackgroundTaskType.METADATA) }
                )
            }
            bulkThumbnailTask?.let { task ->
                LibraryBackgroundTaskCard(
                    task = task,
                    onDismiss = { viewModel.clearBulkTask(LibraryBackgroundTaskType.THUMBNAIL) }
                )
            }

            if (scanProgress.isScanning) {
                ScanProgressCard(
                    progress = scanProgress,
                    onCancel = { viewModel.cancelScan() }
                )
            }

            if (libraries.isEmpty()) {
                WelcomeScreen(
                    onCreateLibrary = { showCreateDialog = true },
                    onImportLibrary = { showImportDialog = true }
                )
            } else {
                LibraryListContent(
                    libraries = libraries,
                    libraryItemCounts = libraryItemCounts,
                    onLibraryClick = { library ->
                        onNavigateToLibrary(library.libraryId)
                    }
                )
            }
        }
    }

    if (showCreateDialog) {
        CreateLibraryDialog(
            open = showCreateDialog,
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, type, path ->
                viewModel.createLibrary(name, type, path)
                showCreateDialog = false
            }
        )
    }

    if (showImportDialog) {
        ImportCalibreDialog(
            open = showImportDialog,
            onDismiss = { showImportDialog = false },
            onConfirm = { name, path ->
                viewModel.importCalibreLibrary(path, name)
                showImportDialog = false
            }
        )
    }
    
    if (showExportDialog) {
        ExportCalibreDialog(
            open = showExportDialog,
            onDismiss = { showExportDialog = false },
            onConfirm = { path ->
                viewModel.exportToCalibre(path)
                showExportDialog = false
            }
        )
    }

    // Show loading or error states
    val currentState = uiState
    when (currentState) {
        is LibraryManagementUiState.Loading -> {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }
        is LibraryManagementUiState.Error -> {
            LaunchedEffect(currentState) {
                snackbarHostState.showSnackbar(
                    message = currentState.message,
                    duration = SnackbarDuration.Long
                )
            }
        }
        is LibraryManagementUiState.Success -> {
            // Content already shown above
        }
    }
}

@Composable
private fun ScanProgressCard(
    progress: MediaScannerService.ScanProgress,
    onCancel: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (progress.progressPercentage != null) {
                        "Scanning Media... ${progress.progressPercentage.toInt()}%"
                    } else {
                        "Scanning Media..."
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                TextButton(onClick = onCancel) {
                    Text("Cancel", color = MaterialTheme.colorScheme.error)
                }
            }

            if (progress.isIndeterminate || progress.progressPercentage == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = (progress.progressPercentage / 100f).coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val countText = if (progress.totalEstimatedCount > 0) {
                    "${progress.scannedCount} / ${progress.totalEstimatedCount} files"
                } else {
                    "${progress.scannedCount} files found"
                }
                Text(
                    text = countText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                if (!progress.currentFileName.isNullOrBlank()) {
                    Text(
                        text = progress.currentFileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryBackgroundTaskCard(
    task: LibraryBackgroundTaskState,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = when (task.status) {
                LibraryBackgroundTaskStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
                LibraryBackgroundTaskStatus.SUCCESS -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = task.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
            LinearProgressIndicator(
                progress = task.progress,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = task.message ?: task.status.name.lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun WelcomeScreen(
    onCreateLibrary: () -> Unit,
    onImportLibrary: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Home,
            contentDescription = "Media image",
            modifier = Modifier.size(120.dp),
            tint = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Welcome to CleverFerret",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Text(
            text = "Your universal media library organizer",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )

        Spacer(modifier = Modifier.height(48.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Get Started",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Create your first media library to start organizing your books, movies, music, and more.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onCreateLibrary,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Create Library")
                    }

                    OutlinedButton(
                        onClick = onImportLibrary,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Import Library")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(32.dp))

        // Features overview
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "🚀 Media Types Supported",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )

                Spacer(modifier = Modifier.height(12.dp))

                val mediaTypes = listOf(
                    "📚 Books: EPUB, PDF, TXT, MOBI",
                    "🎵 Music: MP3, FLAC, OGG, M4A",
                    "🎬 Movies: MP4, MKV, AVI, MOV",
                    "📺 TV Shows: Episode & season tracking",
                    "🎧 Podcasts: RSS feed management",
                    "📄 Documents: Advanced text processing"
                )

                mediaTypes.forEach { type ->
                    Text(
                        text = type,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 2.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryListContent(
    libraries: List<Library>,
    libraryItemCounts: Map<Long, Int>,
    onLibraryClick: (Library) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "Your Libraries",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        items(libraries) { library ->
            val libType = try {
                LibraryType.valueOf(library.type.uppercase())
            } catch (e: Exception) {
                LibraryType.BOOK
            }
            MediaCard(
                library = LibraryItem(
                    id = library.libraryId.toInt(),
                    name = library.name,
                    type = libType,
                    itemCount = libraryItemCounts[library.libraryId] ?: 0
                ),
                onClick = { onLibraryClick(library) }
            )
        }
    }
}

@Composable
fun getLibraryGradientColors(type: String): List<Color> {
    val tokens = runCatching { LocalCFTokens.current }.getOrNull()
    return tokens?.mediaCategories?.gradientFor(type)
        ?: listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
}

fun getLibraryGradientColors(type: String, tokens: CFTokens): List<Color> {
    return tokens.mediaCategories.gradientFor(type)
}

private fun getLibraryIcon(type: String): ImageVector {
    return when (type.uppercase()) {
        "BOOK", "EBOOK" -> Icons.AutoMirrored.Filled.List
        "MOVIE", "TV_SHOW" -> Icons.Default.PlayArrow
        "MUSIC_TRACK", "MUSIC_ALBUM" -> Icons.Default.PlayArrow
        "PODCAST_EPISODE" -> Icons.Default.PlayArrow
        "DOCUMENT" -> Icons.AutoMirrored.Filled.List
        "COMIC" -> Icons.AutoMirrored.Filled.List
        else -> Icons.Default.Star
    }
}

private fun getLibraryTypeDisplayName(type: String): String {
    return when (type.uppercase()) {
        "BOOK" -> "Books"
        "EBOOK" -> "E-Books"
        "MOVIE" -> "Movies"
        "TV_SHOW" -> "TV Shows"
        "MUSIC_TRACK" -> "Music"
        "MUSIC_ALBUM" -> "Music Albums"
        "PODCAST_EPISODE" -> "Podcasts"
        "DOCUMENT" -> "Documents"
        "COMIC" -> "Comics"
        else -> type.lowercase().replaceFirstChar { it.uppercase() }
    }
}
