package com.universalmedialibrary.ui.media

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.PermissionDialog
import com.universalmedialibrary.data.settings.BottomBarPreferences
import com.universalmedialibrary.data.settings.BottomGearPosition
import com.universalmedialibrary.ui.media.components.MediaMiniPlayer
import com.universalmedialibrary.ui.media.navigation.*
import com.universalmedialibrary.ui.main.MainViewModel
import com.universalmedialibrary.ui.components.UiErrorBoundary
import com.universalmedialibrary.ui.media.theme.MediaColors
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import com.universalmedialibrary.utils.rememberPermissionsHandler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Main Activity for Clean media-centric CleverFerret
 * 
 * Entry point for the redesigned app with:
 * - Edge-to-edge display
 * - Responsive navigation (sidebar on tablets, bottom nav on phones)
 * - Global mini-player
 * - Material 3 theming with media app colors
 */
@AndroidEntryPoint
class MediaMainActivity : ComponentActivity() {
    
    @Inject
    lateinit var playbackStateManager: PlaybackStateManager
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        setContent {
            MediaAppRoot(playbackStateManager = playbackStateManager)
        }
    }
}

@Composable
private fun MediaAppRoot(
    playbackStateManager: PlaybackStateManager
) {
    val mainViewModel: MainViewModel = hiltViewModel()
    val palette by mainViewModel.selectedTheme.collectAsStateWithLifecycle(CleverFerretTheme.NAVY_GOLD)
    val darkMode by mainViewModel.darkMode.collectAsStateWithLifecycle(true)
    val reduceMotion by mainViewModel.reduceMotion.collectAsStateWithLifecycle(false)

    CleverFerretTheme(
        palette = palette,
        darkTheme = darkMode,
        reduceMotion = reduceMotion
    ) {
        // Bridge media-centric design tokens to the app-wide theme palette.
        MediaColors.SyncWithMaterialTheme()

        UiErrorBoundary(
            boundaryName = "AppRoot"
        ) {
            MediaMainScreen(
                playbackStateManager = playbackStateManager,
                mainViewModel = mainViewModel
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaMainScreen(
    playbackStateManager: PlaybackStateManager,
    mainViewModel: MainViewModel = hiltViewModel()
) {
    val bottomBarPreferences by mainViewModel.bottomBarPreferences.collectAsStateWithLifecycle(BottomBarPreferences.Default)
    val gearPosition by mainViewModel.bottomGearPosition.collectAsStateWithLifecycle(BottomGearPosition.RIGHT)
    val hasCompletedOnboarding by mainViewModel.hasCompletedOnboarding.collectAsStateWithLifecycle()
    val startDestination = if (hasCompletedOnboarding) MediaRoutes.HOME else MediaRoutes.ONBOARDING

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val currentRouteForNavigation = remember(navBackStackEntry, currentRoute) {
        when (currentRoute) {
            MediaRoutes.LIBRARY -> {
                val mediaType = navBackStackEntry?.arguments?.getString("mediaType")
                if (mediaType.isNullOrBlank()) MediaRoutes.LIBRARY else MediaRoutes.libraryRoute(mediaType)
            }
            else -> currentRoute
        } ?: startDestination
    }
    
    // Check if we should show navigation (hide during onboarding or player screens)
    val showNavigation = remember(currentRoute) {
        currentRoute != null && currentRoute != MediaRoutes.ONBOARDING && !currentRoute.startsWith("player/") && !currentRoute.startsWith("reader/")
    }
    
    // Check if we should show mini player
    val playbackState by playbackStateManager.currentPlayback.collectAsStateWithLifecycle()
    val showMiniPlayer = remember(playbackState, currentRoute) {
        playbackState != null && !currentRoute.orEmpty().startsWith("player/")
    }
    
    // Snackbar state for global messages
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    
    // Check screen size for layout decisions
    val configuration = LocalConfiguration.current
    val isCompact = configuration.screenWidthDp < 600
    
    if (isCompact) {
        // MOBILE LAYOUT: Single Scaffold with proper bottom bar
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                // Bottom bar contains both mini player and navigation
                if (showNavigation) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // Mini player (when playing)
                        AnimatedVisibility(
                            visible = showMiniPlayer,
                            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                        ) {
                            playbackState?.let { state ->
                                MediaMiniPlayer(
                                    state = state,
                                    onTap = {
                                        val route = when (state.playerType) {
                                            "music" -> MediaRoutes.audioPlayerRoute("music")
                                            "audiobook" -> MediaRoutes.audioPlayerRoute("audiobook")
                                            "podcast" -> MediaRoutes.audioPlayerRoute("podcast")
                                            else -> MediaRoutes.audioPlayerRoute("music")
                                        }
                                        navController.navigate(route)
                                    },
                                    onPlayPause = { playbackStateManager.playPause() },
                                    onNext = { playbackStateManager.skipNext() }
                                )
                            }
                        }
                        
                        // Bottom Navigation (always visible on mobile)
                        MediaBottomNavigation(
                            currentRoute = currentRouteForNavigation,
                            onNavigate = { route -> navController.navigate(resolveRouteOrFallback(route)) },
                            bottomBarPreferences = bottomBarPreferences,
                            gearPosition = gearPosition
                        )
                    }
                }
            }
        ) { paddingValues ->
            UiErrorBoundary(
                boundaryName = "NavigationRoot-Mobile",
                onGoHome = {
                    navController.navigate(MediaRoutes.HOME) {
                        popUpTo(MediaRoutes.HOME) { inclusive = false }
                        launchSingleTop = true
                    }
                },
                onReportIssue = {
                    scope.launch {
                        snackbarHostState.showSnackbar("Issue reported for NavigationRoot-Mobile")
                    }
                },
            ) {
                MediaAppNavHost(
                    navController = navController,
                    startDestination = startDestination,
                    onShowSnackbar = { message ->
                        scope.launch {
                            snackbarHostState.showSnackbar(message)
                        }
                    },
                    onShowSnackbarWithAction = { message, actionLabel, onAction ->
                        scope.launch {
                            val result = snackbarHostState.showSnackbar(
                                message = message,
                                actionLabel = actionLabel,
                                duration = SnackbarDuration.Long
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                onAction()
                            }
                        }
                    },
                    modifier = Modifier.padding(paddingValues)
                )
            }
        }
    } else {
        // TABLET/DESKTOP LAYOUT: Sidebar navigation
        Row(modifier = Modifier.fillMaxSize()) {
            var sidebarExpanded by remember { mutableStateOf(configuration.screenWidthDp >= 840) }
            
            MediaSidebar(
                currentRoute = currentRouteForNavigation,
                onNavigate = { route -> navController.navigate(resolveRouteOrFallback(route)) },
                isExpanded = sidebarExpanded,
                onToggleExpanded = { sidebarExpanded = !sidebarExpanded }
            )
            
            Scaffold(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    // Mini player for tablet/desktop
                    AnimatedVisibility(
                        visible = showMiniPlayer,
                        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                    ) {
                        playbackState?.let { state ->
                            MediaMiniPlayer(
                                state = state,
                                onTap = {
                                    val route = when (state.playerType) {
                                        "music" -> MediaRoutes.audioPlayerRoute("music")
                                        "audiobook" -> MediaRoutes.audioPlayerRoute("audiobook")
                                        "podcast" -> MediaRoutes.audioPlayerRoute("podcast")
                                        else -> MediaRoutes.audioPlayerRoute("music")
                                    }
                                    navController.navigate(route)
                                },
                                onPlayPause = { playbackStateManager.playPause() },
                                onNext = { playbackStateManager.skipNext() }
                            )
                        }
                    }
                }
            ) { paddingValues ->
                UiErrorBoundary(
                    boundaryName = "NavigationRoot-Desktop",
                    onGoHome = {
                        navController.navigate(MediaRoutes.HOME) {
                            popUpTo(MediaRoutes.HOME) { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                    onReportIssue = {
                        scope.launch {
                            snackbarHostState.showSnackbar("Issue reported for NavigationRoot-Desktop")
                        }
                    },
                ) {
                    MediaAppNavHost(
                        navController = navController,
                        startDestination = startDestination,
                        onShowSnackbar = { message ->
                            scope.launch {
                                snackbarHostState.showSnackbar(message)
                            }
                        },
                        onShowSnackbarWithAction = { message, actionLabel, onAction ->
                            scope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = message,
                                    actionLabel = actionLabel,
                                    duration = SnackbarDuration.Long
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    onAction()
                                }
                            }
                        },
                        modifier = Modifier.padding(paddingValues)
                    )
                }
            }
        }
    }
}

/**
 * Manages global playback state for mini player
 */
interface PlaybackStateManager {
    val currentPlayback: kotlinx.coroutines.flow.StateFlow<MiniPlayerState?>
    fun playPause()
    fun skipNext()
    fun skipPrevious()
}

data class MiniPlayerState(
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    val progress: Float,
    val isPlaying: Boolean,
    val playerType: String
)
