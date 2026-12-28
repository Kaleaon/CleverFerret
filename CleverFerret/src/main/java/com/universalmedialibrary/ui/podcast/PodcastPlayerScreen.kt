package com.universalmedialibrary.ui.podcast

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.universalmedialibrary.ui.theme.*
import com.universalmedialibrary.core.logging.AppLogger

/**
 * Podcast Player Screen - Working version with metallic theme
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastPlayerScreen(
    episodeId: Long,
    onBack: () -> Unit,
    onNavigateToVisualizer: () -> Unit = {},
    viewModel: PodcastPlayerViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(episodeId) {
        viewModel.loadEpisode(episodeId)
    }

    LaunchedEffect(uiState.isPlaying) {
        while (uiState.isPlaying) {
            kotlinx.coroutines.delay(1000L)
            viewModel.refreshPlaybackPosition()
        }
    }

    Scaffold(
        topBar = {
            MetallicTopAppBar(
                title = {
                    Text(
                        text = "Now Playing",
                        fontWeight = FontWeight.Medium
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        uiState.episode?.let { viewModel.toggleFavorite() }
                    }) {
                        Icon(
                            if (uiState.episode?.favorite == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (uiState.episode?.favorite == true)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurface
                        )
                    }
                    com.universalmedialibrary.ui.visualizer.VisualizerButton(
                        onClick = onNavigateToVisualizer
                    )
                    IconButton(onClick = { 
                        uiState.episode?.let { episode ->
                            try {
                                val shareText = "Check out this podcast episode: ${episode.title}"
                                val sendIntent = Intent().apply {
                                    action = Intent.ACTION_SEND
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                    type = "text/plain"
                                }
                                val shareIntent = Intent.createChooser(sendIntent, "Share episode")
                                context.startActivity(shareIntent)
                            } catch (e: Exception) {
                                // Handle the case where no app can handle the share intent
                                AppLogger.error("PodcastPlayerScreen", "Unhandled exception", e)
                            }
                        }
                    }) {
                        Icon(Icons.Default.Share, contentDescription = "Share")
                    }
                }
            )
        }
    ) { paddingValues ->
            if (uiState.isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (uiState.episode != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.weight(0.5f))

                    // Episode Artwork
                    MetallicCard(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .aspectRatio(1f)
                    ) {
                        AsyncImage(
                    
                            model = uiState.episode?.imageUrl,
                            contentDescription = "Episode Artwork",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }

                    Spacer(modifier = Modifier.height(32.dp))

                    // Episode Info
                    MetallicText(
                        text = uiState.episode?.title ?: "",
                        style = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = uiState.episode?.description ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    // Progress Bar
                    val progress = if (uiState.episode?.duration ?: 0 > 0) {
                        uiState.currentPosition.toFloat() / (uiState.episode?.duration ?: 1).toFloat()
                    } else 0f

                    Column(modifier = Modifier.fillMaxWidth()) {
                        MetallicProgressBar(
                            progress = progress,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatTime(uiState.currentPosition),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatTime(uiState.episode?.duration ?: 0),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(32.dp))

                    // Playback Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Skip Backward
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            MetallicIconButton(
                                onClick = { viewModel.skipBackward() },
                                icon = {
                                    Icon(
                                        when (uiState.skipBackwardIntervalSec) {
                                            INTERVAL_10_SEC -> Icons.Default.Replay10
                                            INTERVAL_30_SEC -> Icons.Default.Replay30
                                            else -> Icons.Default.Replay
                                        },
                                        contentDescription = "Skip Back ${uiState.skipBackwardIntervalSec}s"
                                    )
                                }
                            )
                            Text(
                                text = "${uiState.skipBackwardIntervalSec}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Play/Pause
                        MetallicFAB(
                            onClick = { viewModel.togglePlayPause() },
                            icon = {
                                Icon(
                                    if (uiState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (uiState.isPlaying) "Pause" else "Play",
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        )

                        // Skip Forward
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            MetallicIconButton(
                                onClick = { viewModel.skipForward() },
                                icon = {
                                    Icon(
                                        when (uiState.skipForwardIntervalSec) {
                                            INTERVAL_10_SEC -> Icons.Default.Forward10
                                            INTERVAL_30_SEC -> Icons.Default.Forward30
                                            else -> Icons.Default.FastForward
                                        },
                                        contentDescription = "Skip Forward ${uiState.skipForwardIntervalSec}s"
                                    )
                                }
                            )
                            Text(
                                text = "${uiState.skipForwardIntervalSec}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Mark as Played button
                    MetallicButton(
                        text = "Mark as Played",
                        onClick = { viewModel.markAsPlayed() },
                        modifier = Modifier.fillMaxWidth(0.6f)
                    )

                    Spacer(modifier = Modifier.weight(0.5f))
                }
            } else {
                // Empty state
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(
                            Icons.Default.Podcasts,
                            contentDescription = "Media image",
                            modifier = Modifier.size(80.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "No Episode Loaded",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Select an episode to play",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }

            // Error message
            uiState.error?.let { error ->
                Snackbar(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(error)
                }
            }
        }
    }

private const val INTERVAL_10_SEC = 10
private const val INTERVAL_30_SEC = 30

private fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds / 1000).toInt()
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60

    return if (minutes >= 60) {
        val hours = minutes / 60
        val remainingMinutes = minutes % 60
        "%d:%02d:%02d".format(hours, remainingMinutes, remainingSeconds)
    } else {
        "%d:%02d".format(minutes, remainingSeconds)
    }
}
