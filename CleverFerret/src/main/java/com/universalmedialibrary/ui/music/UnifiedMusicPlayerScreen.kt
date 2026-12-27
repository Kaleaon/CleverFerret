package com.universalmedialibrary.ui.music

import com.universalmedialibrary.utils.media.formatAsMediaTime
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.services.music.PlaylistMode
import com.universalmedialibrary.ui.components.BookmarksDialog
import com.universalmedialibrary.ui.icons.PhosphorIcons
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import com.universalmedialibrary.ui.music.components.CreatePlaylistDialog
import com.universalmedialibrary.ui.player.SyncedLyricsDisplay
import com.universalmedialibrary.ui.player.SyncedLyricsViewModel
import kotlinx.coroutines.isActive

/**
 * Unified Music Player Screen
 * 
 * Single canonical player handling:
 * - All music playback controls (play/pause, seek, skip, shuffle, repeat, favorite, speed, volume, equalizer, sleep timer, queue, visualizer)
 * - Synced lyrics display
 * - Audio metadata and track details views
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@Composable
fun UnifiedMusicPlayerScreen(
    onNavigateBack: () -> Unit,
    onNavigateToQueue: () -> Unit,
    onNavigateToAlbum: (String) -> Unit = {},
    onNavigateToVisualizer: () -> Unit = {},
    playerType: String = "music",
    mediaId: String? = null,
    viewModel: MusicPlayerViewModel = hiltViewModel(),
    lyricsViewModel: SyncedLyricsViewModel = hiltViewModel()
) {
    val isAudiobookMode = playerType.equals("audiobook", ignoreCase = true)
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val currentTrackMetadata by viewModel.currentTrackMetadata.collectAsStateWithLifecycle()
    val playlistMode by viewModel.playlistMode.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val playbackSpeed by viewModel.playbackSpeed.collectAsStateWithLifecycle()
    val volume by viewModel.volume.collectAsStateWithLifecycle()
    val equalizerPreset by viewModel.equalizerPreset.collectAsStateWithLifecycle()
    val voiceBoostEnabled by viewModel.voiceBoostEnabled.collectAsStateWithLifecycle()
    val voiceBoostGainMb by viewModel.voiceBoostGainMb.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isFavorite.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val chapters by viewModel.chapters.collectAsStateWithLifecycle()
    val hasSavedBookSpeed by viewModel.hasSavedBookSpeed.collectAsStateWithLifecycle()
    val sleepTimerState by viewModel.sleepTimerState.collectAsStateWithLifecycle()
    val audioPlaybackPreferences by viewModel.audioPlaybackPreferences.collectAsStateWithLifecycle()
    val lyricsUiState by lyricsViewModel.uiState.collectAsStateWithLifecycle()

    var currentPosition by remember { mutableLongStateOf(0L) }
    var isDragging by remember { mutableStateOf(false) }
    
    // Dialog & section states
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showVolumeDialog by remember { mutableStateOf(false) }
    var showEqualizerDialog by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showChaptersSheet by remember { mutableStateOf(false) }
    var showSkipIntervalsSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showTrackDetailsDialog by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }

    val activeChapterIndex = remember(chapters, currentPosition, currentTrack?.id) {
        viewModel.getActiveChapterIndex(currentPosition)
    }
    val activeChapter = chapters.getOrNull(activeChapterIndex)

    LaunchedEffect(isAudiobookMode) {
        viewModel.setAudiobookMode(isAudiobookMode)
    }

    LaunchedEffect(mediaId) {
        val requestedId = mediaId?.trim()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        viewModel.setAudiobookMode(isAudiobookMode)
        viewModel.loadAndPlayMediaById(requestedId)
    }

    LaunchedEffect(currentTrack?.id) {
        if (currentTrack != null) {
            currentPosition = viewModel.getCurrentPosition()
            viewModel.loadEnhancedMetadata()
        }
    }

    LaunchedEffect(playbackState.isPlaying) {
        while (playbackState.isPlaying && isActive) {
            try {
                if (!isDragging) {
                    currentPosition = viewModel.getCurrentPosition()
                }
            } catch (e: Exception) {
                // Ignore position update errors
            }
            kotlinx.coroutines.delay(1000)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Now Playing",
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToQueue) {
                        BadgedBox(
                            badge = {
                                if (queue.isNotEmpty()) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ) {
                                        Text("${queue.size}")
                                    }
                                }
                            }
                        ) {
                            Icon(PhosphorIcons.QueueMusic, contentDescription = "Queue")
                        }
                    }
                    
                    if (isAudiobookMode) {
                        IconButton(onClick = { showChaptersSheet = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                                contentDescription = "Chapters"
                            )
                        }
                        IconButton(onClick = { showBookmarksDialog = true }) {
                            BadgedBox(
                                badge = {
                                    if (bookmarks.isNotEmpty()) {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ) {
                                            Text("${bookmarks.size}")
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Bookmark, contentDescription = "Bookmarks")
                            }
                        }
                    } else {
                        com.universalmedialibrary.ui.visualizer.VisualizerButton(
                            onClick = onNavigateToVisualizer
                        )
                    }

                    if (sleepTimerState.isActive) {
                        IconButton(onClick = { showSleepTimerDialog = true }) {
                            BadgedBox(
                                badge = {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ) {
                                        Text(sleepTimerState.minutesRemaining.toString())
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Timer, contentDescription = "Sleep Timer Active")
                            }
                        }
                    }
                    
                    var showMoreMenu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Track Info & Metadata") },
                                onClick = {
                                    showTrackDetailsDialog = true
                                    showMoreMenu = false
                                },
                                leadingIcon = { Icon(Icons.Default.Info, null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Add to Playlist") },
                                onClick = {
                                    showAddToPlaylistDialog = true
                                    showMoreMenu = false
                                },
                                leadingIcon = { Icon(Icons.Default.Add, null) }
                            )
                            if (isAudiobookMode) {
                                DropdownMenuItem(
                                    text = { Text("Chapters") },
                                    onClick = {
                                        showChaptersSheet = true
                                        showMoreMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, null) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Skip Intervals") },
                                    onClick = {
                                        showSkipIntervalsSheet = true
                                        showMoreMenu = false
                                    },
                                    leadingIcon = { Icon(Icons.Default.Tune, null) }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Bookmarks") },
                                onClick = {
                                    showBookmarksDialog = true
                                    showMoreMenu = false
                                },
                                leadingIcon = { Icon(Icons.Default.Bookmark, null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Sleep Timer") },
                                onClick = {
                                    showSleepTimerDialog = true
                                    showMoreMenu = false
                                },
                                leadingIcon = { Icon(Icons.Default.Timer, null) }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        }
    ) { paddingValues ->
        if (currentTrack != null) {
            val surfaceColor = MaterialTheme.colorScheme.surface
            val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
            val backgroundBrush = remember(surfaceColor, surfaceVariantColor) {
                Brush.verticalGradient(
                    colors = listOf(
                        surfaceColor,
                        surfaceVariantColor.copy(alpha = 0.3f)
                    )
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(brush = backgroundBrush)
            ) {
                val isTimedSleepTimerActive = sleepTimerState.isActive && !sleepTimerState.isEndOfChapter
                val showShakeToExtendPill = isTimedSleepTimerActive &&
                    audioPlaybackPreferences.shakeToExtendEnabled &&
                    viewModel.isShakeToExtendAvailable
                if (showShakeToExtendPill) {
                    AssistChip(
                        onClick = { showSleepTimerDialog = true },
                        label = {
                            Text("Shake to extend (+${audioPlaybackPreferences.shakeExtendMinutes}m)")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Vibration,
                                contentDescription = null,
                                modifier = Modifier.size(AssistChipDefaults.IconSize)
                            )
                        },
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = MediaSpacing.SM)
                    )
                }

                currentTrack?.let { track ->
                    AlbumArtSection(
                        track = track,
                        isPlaying = playbackState.isPlaying,
                        onAlbumClick = { tr ->
                            tr.album?.let { album ->
                                onNavigateToAlbum(album)
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                currentTrack?.let { track ->
                    if (isAudiobookMode) {
                        AudiobookTrackInfoSection(
                            track = track,
                            activeChapter = activeChapter,
                            activeChapterIndex = activeChapterIndex,
                            onOpenChapters = { showChaptersSheet = true },
                            modifier = Modifier.padding(horizontal = MediaSpacing.XL)
                        )
                    } else {
                        EnhancedTrackInfoSection(
                            track = track,
                            metadata = currentTrackMetadata,
                            onShowDetails = { showTrackDetailsDialog = true },
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                    val duration = currentTrack?.duration ?: 1L
                    val progress = if (duration > 0) currentPosition.toFloat() / duration.toFloat() else 0f

                    Slider(
                        value = progress.coerceIn(0f, 1f),
                        onValueChange = { newProgress ->
                            val newPosition = (newProgress * duration).toLong()
                            currentPosition = newPosition
                            viewModel.seekTo(newPosition)
                        },
                        onValueChangeFinished = { isDragging = false },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = currentPosition.formatAsMediaTime(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = currentTrack?.duration.formatAsMediaTime(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (isAudiobookMode) {
                    AudiobookTransportControls(
                        isPlaying = playbackState.isPlaying,
                        skipBackwardSec = audioPlaybackPreferences.skipBackwardIntervalSec,
                        skipForwardSec = audioPlaybackPreferences.skipForwardIntervalSec,
                        canSkipPreviousChapter = true,
                        canSkipNextChapter = activeChapterIndex < chapters.lastIndex || queue.size > 1,
                        onPreviousChapter = {
                            viewModel.previousChapter(currentPosition)?.let { currentPosition = it }
                        },
                        onSkipBackward = {
                            viewModel.seekBackward()
                            currentPosition = viewModel.getCurrentPosition()
                        },
                        onPlayPause = viewModel::togglePlayPause,
                        onSkipForward = {
                            viewModel.seekForward()
                            currentPosition = viewModel.getCurrentPosition()
                        },
                        onNextChapter = {
                            viewModel.nextChapter(currentPosition)?.let { currentPosition = it }
                        },
                        modifier = Modifier.padding(horizontal = MediaSpacing.XL)
                    )

                    Spacer(modifier = Modifier.height(MediaSpacing.MD))

                    AudiobookSecondaryControls(
                        playbackSpeed = playbackSpeed,
                        hasSavedBookSpeed = hasSavedBookSpeed,
                        skipSilenceEnabled = audioPlaybackPreferences.skipSilence,
                        sleepTimerActive = sleepTimerState.isActive,
                        onSpeedClick = { showSpeedDialog = true },
                        onToggleSkipSilence = viewModel::toggleSkipSilence,
                        onIntervalsClick = { showSkipIntervalsSheet = true },
                        onSleepTimerClick = { showSleepTimerDialog = true },
                        modifier = Modifier.padding(horizontal = MediaSpacing.XL)
                    )
                } else {
                    EnhancedControlButtonsSection(
                        isPlaying = playbackState.isPlaying,
                        playlistMode = playlistMode,
                        canSkipPrevious = true,
                        canSkipNext = queue.size > 1,
                        onPlayPause = viewModel::togglePlayPause,
                        onSkipPrevious = viewModel::skipToPrevious,
                        onSkipNext = viewModel::skipToNext,
                        onSeekBackward = { viewModel.seekBackward() },
                        onSeekForward = { viewModel.seekForward() },
                        onToggleShuffle = viewModel::toggleShuffle,
                        onToggleRepeat = viewModel::toggleRepeat,
                        isFavorite = isFavorite,
                        onToggleFavorite = viewModel::toggleFavorite,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    CompactSecondaryControls(
                        volume = volume,
                        speed = playbackSpeed,
                        onVolumeClick = { showVolumeDialog = true },
                        onSpeedClick = { showSpeedDialog = true },
                        onEqualizerClick = { showEqualizerDialog = true },
                        onShareClick = viewModel::shareTrack,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { showLyrics = !showLyrics }) {
                            Icon(
                                imageVector = if (showLyrics) Icons.Default.MusicNote else Icons.Default.Lyrics,
                                contentDescription = "Lyrics"
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (showLyrics) "Hide Lyrics" else "Show Lyrics")
                        }

                        if (showLyrics) {
                            if (lyricsUiState.isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                IconButton(
                                    onClick = {
                                        if (currentTrack != null) {
                                            lyricsViewModel.refreshLyrics()
                                        }
                                    },
                                    enabled = currentTrack != null
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Lyrics")
                                }
                            }
                        }
                    }

                    if (showLyrics) {
                        Spacer(modifier = Modifier.height(8.dp))
                        ElevatedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 180.dp, max = 260.dp)
                                .padding(horizontal = 24.dp)
                        ) {
                            SyncedLyricsDisplay(
                                track = currentTrack,
                                currentPositionMs = currentPosition,
                                modifier = Modifier.fillMaxSize(),
                                viewModel = lyricsViewModel
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        PhosphorIcons.MusicNote,
                        contentDescription = "Music note",
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "No music playing",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Select a song from your library",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (playbackState.hasError) {
            LaunchedEffect(playbackState.error) {
                snackbarHostState.showSnackbar(
                    message = playbackState.error ?: "Playback error",
                    duration = SnackbarDuration.Long
                )
            }
        }
    }

    if (showSpeedDialog) {
        EnhancedPlaybackSpeedDialog(
            currentSpeed = playbackSpeed,
            onSpeedSelected = viewModel::setPlaybackSpeed,
            onDismiss = { showSpeedDialog = false }
        )
    }

    if (showVolumeDialog) {
        EnhancedVolumeDialog(
            currentVolume = volume,
            onVolumeChange = viewModel::setVolume,
            onDismiss = { showVolumeDialog = false }
        )
    }

    if (showEqualizerDialog) {
        EqualizerDialog(
            currentPreset = equalizerPreset,
            onPresetSelected = viewModel::setEqualizerPreset,
            onDismiss = { showEqualizerDialog = false },
            voiceBoostEnabled = voiceBoostEnabled,
            voiceBoostGainMb = voiceBoostGainMb,
            onVoiceBoostEnabledChange = viewModel::setVoiceBoostEnabled,
            onVoiceBoostGainChange = viewModel::setVoiceBoostGainMb
        )
    }

    if (showSleepTimerDialog) {
        SleepTimerDialog(
            onTimerSet = viewModel::startSleepTimer,
            onDismiss = { showSleepTimerDialog = false },
            sleepTimerState = sleepTimerState,
            onAddTime = viewModel::addSleepTimerMinutes,
            onCancelTimer = viewModel::stopSleepTimer,
            shakeConfig = ShakeToExtendConfig(
                enabled = audioPlaybackPreferences.shakeToExtendEnabled,
                extendMinutes = audioPlaybackPreferences.shakeExtendMinutes,
                isSensorAvailable = viewModel.isShakeToExtendAvailable,
                onEnabledChange = viewModel::setShakeToExtendEnabled,
                onExtendMinutesChange = viewModel::setShakeExtendMinutes
            )
        )
    }

    if (showChaptersSheet) {
        AudiobookChapterListSheet(
            chapters = chapters,
            activeChapterIndex = activeChapterIndex,
            onChapterSelected = { index ->
                viewModel.selectChapter(index)?.let { targetPos ->
                    currentPosition = targetPos
                }
            },
            onDismiss = { showChaptersSheet = false }
        )
    }

    if (showSkipIntervalsSheet) {
        SkipIntervalsBottomSheet(
            skipBackwardSec = audioPlaybackPreferences.skipBackwardIntervalSec,
            skipForwardSec = audioPlaybackPreferences.skipForwardIntervalSec,
            onSkipBackwardSelected = viewModel::setSkipBackwardIntervalSec,
            onSkipForwardSelected = viewModel::setSkipForwardIntervalSec,
            onDismiss = { showSkipIntervalsSheet = false }
        )
    }

    if (showBookmarksDialog) {
        BookmarksDialog(
            bookmarks = bookmarks,
            onBookmarkSelect = { bookmark ->
                currentPosition = bookmark.position
                viewModel.jumpToBookmark(bookmark)
            },
            onBookmarkDelete = { bookmark ->
                viewModel.deleteBookmark(bookmark.bookmarkId)
            },
            onDismiss = { showBookmarksDialog = false },
            onAddBookmark = { note ->
                viewModel.addBookmark(note)
            }
        )
    }

    if (showAddToPlaylistDialog) {
        val playlists by viewModel.playlists.collectAsStateWithLifecycle()
        AddToPlaylistDialog(
            playlists = playlists.map { it.name },
            onPlaylistSelected = { playlistName ->
                val playlist = playlists.find { it.name == playlistName }
                playlist?.let { viewModel.addToPlaylist(it.playlistId) }
                showAddToPlaylistDialog = false
            },
            onCreateNew = {
                showAddToPlaylistDialog = false
                showCreatePlaylistDialog = true
            },
            onDismiss = { showAddToPlaylistDialog = false }
        )
    }

    if (showTrackDetailsDialog && currentTrack != null) {
        TrackDetailsDialog(
            track = currentTrack!!,
            metadata = currentTrackMetadata,
            onDismiss = { showTrackDetailsDialog = false }
        )
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylistDialog = false },
            onConfirm = { playlistName ->
                viewModel.createPlaylistWithCurrentTrack(playlistName)
                showCreatePlaylistDialog = false
            }
        )
    }
}
