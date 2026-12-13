package com.universalmedialibrary.ui.media.screens

import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.services.MediaScannerService
import com.universalmedialibrary.ui.media.theme.*
import com.universalmedialibrary.ui.media.viewmodels.OnboardingViewModel
import com.universalmedialibrary.utils.PermissionState
import com.universalmedialibrary.utils.PermissionsHandler
import com.universalmedialibrary.utils.rememberPermissionsHandler
import kotlinx.coroutines.launch

/**
 * Clean Media-Centric Onboarding Screen
 * 
 * Welcome new users with essential setup steps:
 * - App introduction
 * - Storage permission setup & library scan
 * - Readiness check
 */

@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnboardingScreen(
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    onImportFolder: (() -> Unit)? = null,
    onRestoreBackup: (() -> Unit)? = null,
    onConnectServer: (() -> Unit)? = null,
    viewModel: OnboardingViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val pages = listOf(
        OnboardingPage.Welcome,
        OnboardingPage.Storage,
        OnboardingPage.Ready
    )
    
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val coroutineScope = rememberCoroutineScope()
    val totalMediaItems by viewModel.totalMediaItemsCount.collectAsStateWithLifecycle()
    val isScanDispatched by viewModel.isScanDispatched.collectAsStateWithLifecycle()
    val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
    var permissionsRequested by remember { mutableStateOf(false) }
    var pendingCompletion by remember { mutableStateOf(false) }

    val handleComplete = {
        viewModel.completeOnboarding(onComplete)
    }

    val permissionState = rememberPermissionsHandler(
        onAllPermissionsGranted = {
            viewModel.triggerInitialScan()
            if (pendingCompletion) {
                handleComplete()
            }
        },
        onPermissionsDenied = {
            if (pendingCompletion) {
                handleComplete()
            }
        }
    )

    val requestPermissionsOrComplete = {
        val hasStorage = PermissionsHandler.hasStoragePermissions(context) ||
            permissionState.hasStoragePermissions ||
            permissionState.hasAllPermissions
        if (!hasStorage && !permissionsRequested) {
            permissionsRequested = true
            pendingCompletion = true
            permissionState.requestPermissions()
        } else {
            handleComplete()
        }
    }
    
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MediaColors.Background,
                        MediaColors.BackgroundElevated
                    )
                )
            )
    ) {
        // Page content
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { pageIndex ->
            when (pages[pageIndex]) {
                OnboardingPage.Welcome -> WelcomePage()
                OnboardingPage.Storage -> StoragePage(
                    permissionState = permissionState,
                    scanProgress = scanProgress,
                    onPermissionRequested = { permissionsRequested = true },
                    onImportFolder = onImportFolder,
                    onRestoreBackup = onRestoreBackup,
                    onConnectServer = onConnectServer
                )
                OnboardingPage.Ready -> ReadyPage(
                    hasStoragePermissions = PermissionsHandler.hasStoragePermissions(context) ||
                        permissionState.hasStoragePermissions ||
                        permissionState.hasAllPermissions,
                    totalMediaItems = totalMediaItems,
                    isScanDispatched = isScanDispatched,
                    scanProgress = scanProgress,
                    onTriggerScan = { viewModel.triggerInitialScan() },
                    onImportFolder = onImportFolder
                )
            }
        }
        
        // Bottom navigation
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(MediaSpacing.XL),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Page indicators
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(pages.size) { index ->
                    val isSelected = pagerState.currentPage == index
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(if (isSelected) 10.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) MediaColors.AccentPrimary
                                else MediaColors.TextTertiary
                            )
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(MediaSpacing.LG))
            
            // Navigation buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Back/Skip button
                if (pagerState.currentPage > 0) {
                    TextButton(
                        onClick = {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        }
                    ) {
                        Icon(Icons.Default.ChevronLeft, null)
                        Text("Back")
                    }
                } else {
                    TextButton(
                        onClick = requestPermissionsOrComplete
                    ) {
                        Text("Skip")
                    }
                }
                
                // Next/Done button
                Button(
                    onClick = {
                        if (pagerState.currentPage == pages.size - 1) {
                            requestPermissionsOrComplete()
                        } else {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MediaColors.AccentPrimary
                    )
                ) {
                    Text(
                        text = if (pagerState.currentPage == pages.size - 1) "Get Started" else "Next",
                        fontWeight = FontWeight.SemiBold
                    )
                    if (pagerState.currentPage < pages.size - 1) {
                        Icon(Icons.Default.ChevronRight, null)
                    }
                }
            }
        }
    }
}

// =============================================================================
// ONBOARDING PAGES
// =============================================================================

private enum class OnboardingPage {
    Welcome, Storage, Ready
}

@Composable
private fun WelcomePage() {
    OnboardingPageContent(
        icon = Icons.Default.AutoAwesome,
        iconColor = MediaColors.AccentPrimary,
        title = "Welcome to Clever Ferret",
        description = "Your universal media library, beautifully organized. " +
                "Books, audiobooks, music, podcasts, comics, movies, and more – all in one elegant app."
    ) {
        // Logo or animation could go here
        Surface(
            shape = CircleShape,
            color = MediaColors.AccentPrimary.copy(alpha = 0.1f),
            modifier = Modifier.size(160.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Pets, // Ferret-like icon
                contentDescription = "Media image",
                tint = MediaColors.AccentPrimary,
                modifier = Modifier.padding(MediaSpacing.XL)
            )
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@Composable
private fun StoragePage(
    permissionState: PermissionState,
    scanProgress: MediaScannerService.ScanProgress = MediaScannerService.ScanProgress(),
    onPermissionRequested: () -> Unit,
    onImportFolder: (() -> Unit)? = null,
    onRestoreBackup: (() -> Unit)? = null,
    onConnectServer: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var hasTriggeredScan by remember { mutableStateOf(false) }

    fun triggerScan() {
        if (!hasTriggeredScan) {
            hasTriggeredScan = true
            val intent = Intent(context, MediaScannerService::class.java).apply {
                action = MediaScannerService.ACTION_SCAN_ALL
            }
            context.startForegroundService(intent)
        }
    }

    val hasStoragePermission = PermissionsHandler.hasStoragePermissions(context) ||
        permissionState.hasStoragePermissions ||
        permissionState.hasAllPermissions

    LaunchedEffect(hasStoragePermission) {
        if (hasStoragePermission) {
            triggerScan()
        }
    }

    OnboardingPageContent(
        icon = Icons.Default.Folder,
        iconColor = MediaColors.Warning,
        title = "Set Up Your Library",
        description = if (hasStoragePermission) "Scanning and building your media library..." else "Grant storage access to scan your media files"
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (!hasStoragePermission) {
                Button(
                    onClick = {
                        onPermissionRequested()
                        permissionState.requestPermissions()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MediaColors.AccentPrimary
                    )
                ) {
                    Icon(Icons.Default.Security, null)
                    Spacer(modifier = Modifier.width(MediaSpacing.SM))
                    Text("Grant Storage Access")
                }

                if (permissionState.showRationale) {
                    Text(
                        text = "Storage access is required to automatically discover books, music, and videos stored on your device.",
                        style = MediaTypography.BodySmall,
                        color = MediaColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = MediaSpacing.MD)
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(MediaCorners.MD),
                    color = MediaColors.Success.copy(alpha = 0.1f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(MediaSpacing.MD),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Access granted",
                            tint = MediaColors.Success
                        )
                        Spacer(modifier = Modifier.width(MediaSpacing.SM))
                        Text(
                            text = "Storage access granted!",
                            color = MediaColors.Success,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(MediaSpacing.SM))

                // Real-time scan progress feedback
                Surface(
                    shape = RoundedCornerShape(MediaCorners.MD),
                    color = MediaColors.BackgroundElevated,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(MediaSpacing.MD),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (scanProgress.isScanning) Icons.Default.Sync else Icons.Default.Check,
                                    contentDescription = "Scan status",
                                    tint = MediaColors.AccentPrimary
                                )
                                Spacer(modifier = Modifier.width(MediaSpacing.SM))
                                Text(
                                    text = if (scanProgress.isScanning) "Indexing Media Files" else "Media Scanner Ready",
                                    style = MediaTypography.BodyMedium,
                                    color = MediaColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (scanProgress.itemsFound > 0) {
                                Surface(
                                    shape = RoundedCornerShape(MediaCorners.SM),
                                    color = MediaColors.AccentPrimary.copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = "${scanProgress.itemsFound} items found",
                                        style = MediaTypography.LabelSmall,
                                        color = MediaColors.AccentPrimary,
                                        modifier = Modifier.padding(horizontal = MediaSpacing.SM, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        if (scanProgress.isScanning) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = MediaSpacing.XS),
                                color = MediaColors.AccentPrimary,
                                trackColor = MediaColors.Background
                            )
                        }

                        if (scanProgress.statusText.isNotBlank()) {
                            Text(
                                text = scanProgress.statusText,
                                style = MediaTypography.LabelSmall,
                                color = MediaColors.TextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            OnboardingSetupActions(
                onImportFolder = onImportFolder,
                onRestoreBackup = onRestoreBackup,
                onConnectServer = onConnectServer
            )
        }
    }
}

@Suppress("FunctionNaming")
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingSetupActions(
    onImportFolder: (() -> Unit)?,
    onRestoreBackup: (() -> Unit)?,
    onConnectServer: (() -> Unit)?
) {
    if (onImportFolder == null && onRestoreBackup == null && onConnectServer == null) {
        return
    }
    Spacer(modifier = Modifier.height(MediaSpacing.SM))
    Text(
        text = "Or add your media another way",
        style = MediaTypography.LabelMedium,
        color = MediaColors.TextSecondary,
        textAlign = TextAlign.Center
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        if (onImportFolder != null) {
            OutlinedButton(onClick = onImportFolder) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(modifier = Modifier.width(MediaSpacing.SM))
                Text("Pick a Folder")
            }
        }
        if (onRestoreBackup != null) {
            OutlinedButton(onClick = onRestoreBackup) {
                Icon(Icons.Default.Restore, contentDescription = null)
                Spacer(modifier = Modifier.width(MediaSpacing.SM))
                Text("Restore Backup")
            }
        }
        if (onConnectServer != null) {
            OutlinedButton(onClick = onConnectServer) {
                Icon(Icons.Default.Cloud, contentDescription = null)
                Spacer(modifier = Modifier.width(MediaSpacing.SM))
                Text("Connect Server")
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadyPage(
    hasStoragePermissions: Boolean,
    totalMediaItems: Int,
    isScanDispatched: Boolean,
    scanProgress: MediaScannerService.ScanProgress = MediaScannerService.ScanProgress(),
    onTriggerScan: () -> Unit,
    onImportFolder: (() -> Unit)? = null
) {
    LaunchedEffect(hasStoragePermissions) {
        if (hasStoragePermissions && !isScanDispatched) {
            onTriggerScan()
        }
    }
    OnboardingPageContent(
        icon = Icons.Default.Celebration,
        iconColor = MediaColors.Success,
        title = "You're All Set!",
        description = "Your library is ready. Enjoy your media collection!"
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                shape = CircleShape,
                color = MediaColors.Success.copy(alpha = 0.1f),
                modifier = Modifier.size(100.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Ready",
                    tint = MediaColors.Success,
                    modifier = Modifier.padding(MediaSpacing.LG)
                )
            }

            Spacer(modifier = Modifier.height(MediaSpacing.SM))

            Surface(
                shape = RoundedCornerShape(MediaCorners.MD),
                color = MediaColors.BackgroundElevated,
                modifier = Modifier.fillMaxWidth()
            ) {
                ReadyPageStatusContent(
                    hasStoragePermissions = hasStoragePermissions,
                    totalMediaItems = totalMediaItems,
                    scanProgress = scanProgress,
                    onTriggerScan = onTriggerScan,
                    onImportFolder = onImportFolder
                )
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadyPageStatusContent(
    hasStoragePermissions: Boolean,
    totalMediaItems: Int,
    scanProgress: MediaScannerService.ScanProgress,
    onTriggerScan: () -> Unit,
    onImportFolder: (() -> Unit)?
) {
    Column(
        modifier = Modifier.padding(MediaSpacing.MD),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        when {
            scanProgress.isScanning -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MediaColors.AccentPrimary
                    )
                    Spacer(modifier = Modifier.width(MediaSpacing.SM))
                    Text(
                        text = scanProgress.statusText.ifBlank { "Scanning device for media files..." },
                        style = MediaTypography.BodyMedium,
                        color = MediaColors.TextPrimary
                    )
                }
            }
            totalMediaItems > 0 -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LibraryMusic,
                        contentDescription = "Scan status",
                        tint = MediaColors.AccentPrimary
                    )
                    Spacer(modifier = Modifier.width(MediaSpacing.SM))
                    Text(
                        text = "$totalMediaItems items indexed in library",
                        style = MediaTypography.BodyMedium,
                        color = MediaColors.TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            hasStoragePermissions -> {
                Text(
                    text = "No media files found yet",
                    style = MediaTypography.BodyMedium,
                    color = MediaColors.TextPrimary,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Pick a folder to import your library or run a scan again.",
                    style = MediaTypography.BodySmall,
                    color = MediaColors.TextSecondary,
                    textAlign = TextAlign.Center
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
                ) {
                    if (onImportFolder != null) {
                        Button(
                            onClick = onImportFolder,
                            colors = ButtonDefaults.buttonColors(containerColor = MediaColors.AccentPrimary)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(MediaSpacing.SM))
                            Text("Pick a Folder")
                        }
                    }
                    OutlinedButton(onClick = onTriggerScan) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(MediaSpacing.SM))
                        Text("Scan Again")
                    }
                }
            }
            else -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Warning",
                        tint = MediaColors.Warning
                    )
                    Spacer(modifier = Modifier.width(MediaSpacing.SM))
                    Text(
                        text = "Storage access skipped. Grant access later in Settings.",
                        style = MediaTypography.BodyMedium,
                        color = MediaColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
                if (onImportFolder != null) {
                    OutlinedButton(onClick = onImportFolder) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(MediaSpacing.SM))
                        Text("Pick a Folder")
                    }
                }
            }
        }
    }
}

// =============================================================================
// HELPER COMPONENTS
// =============================================================================

@Composable
private fun OnboardingPageContent(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    description: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(MediaSpacing.XL)
            .padding(bottom = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = "Media image",
            tint = iconColor,
            modifier = Modifier.size(48.dp)
        )
        
        Spacer(modifier = Modifier.height(MediaSpacing.LG))
        
        Text(
            text = title,
            style = MediaTypography.TitleLarge,
            color = MediaColors.TextPrimary,
            textAlign = TextAlign.Center,
            fontWeight = FontWeight.Bold
        )
        
        Spacer(modifier = Modifier.height(MediaSpacing.SM))
        
        Text(
            text = description,
            style = MediaTypography.BodyMedium,
            color = MediaColors.TextSecondary,
            textAlign = TextAlign.Center
        )
        
        Spacer(modifier = Modifier.height(MediaSpacing.XL))
        
        content()
    }
}
