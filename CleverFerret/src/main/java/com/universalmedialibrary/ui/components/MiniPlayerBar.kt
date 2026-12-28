package com.universalmedialibrary.ui.components

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import coil.compose.AsyncImage
import com.universalmedialibrary.ui.modern.theme.currentMediaCategoryColors

/**
 * Mini player bar shown at the bottom of screens when media is playing
 * Provides quick access to playback controls
 */
@Composable
fun MiniPlayerBar(
    title: String,
    artist: String? = null,
    coverUrl: String? = null,
    mediaType: String = "MUSIC",
    isPlaying: Boolean,
    progress: Float = 0f,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playStateText = if (isPlaying) "Playing" else "Paused"
    val progressPercent = (progress * 100).toInt()
    val playerStateDesc = "$playStateText - $progressPercent% complete"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .dynamicStateDescription(playerStateDesc, LiveRegionMode.Polite)
            .clickable(onClick = onExpand),
        tonalElevation = 8.dp,
        shadowElevation = 8.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Progress indicator
            LinearProgressIndicator(
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Album art / thumbnail
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                ) {
                    if (coverUrl != null) {
                        AsyncImage(
                    
                            model = coverUrl,
                            contentDescription = "Cover",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        val categories = currentMediaCategoryColors()
                        val colorScheme = MaterialTheme.colorScheme
                        val colors = remember(mediaType, categories) {
                            categories.gradientFor(mediaType)
                        }
                        val iconTint = remember(colors, colorScheme) {
                            categories.contentColorFor(colors, colorScheme)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.linearGradient(colors)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when (mediaType.uppercase()) {
                                    "MUSIC" -> Icons.Default.MusicNote
                                    "AUDIOBOOK", "PODCAST" -> Icons.Default.Headphones
                                    "BOOK" -> Icons.Default.Book
                                    "VIDEO", "MOVIE" -> Icons.Default.Movie
                                    else -> Icons.Default.PlayArrow
                                },
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                // Title and artist info
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    artist?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Playback controls
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onPlayPause) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    IconButton(onClick = onSkipNext) {
                        Icon(
                            Icons.Default.SkipNext,
                            contentDescription = "Next",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Mini player bar with animation - slides in from bottom when active
 */
@Composable
fun AnimatedMiniPlayerBar(
    isVisible: Boolean,
    title: String,
    artist: String? = null,
    coverUrl: String? = null,
    mediaType: String = "MUSIC",
    isPlaying: Boolean,
    progress: Float = 0f,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onExpand: () -> Unit
) {
    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
    ) {
        MiniPlayerBar(
            title = title,
            artist = artist,
            coverUrl = coverUrl,
            mediaType = mediaType,
            isPlaying = isPlaying,
            progress = progress,
            onPlayPause = onPlayPause,
            onSkipNext = onSkipNext,
            onExpand = onExpand
        )
    }
}

/**
 * Compact mini player for phones
 */
@Composable
fun CompactMiniPlayer(
    title: String,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playStateText = if (isPlaying) "Playing" else "Paused"
    val compactStateDesc = "$playStateText - $title"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .dynamicStateDescription(compactStateDesc, LiveRegionMode.Polite)
            .clickable(onClick = onClick),
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Default.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onPlayPause) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play"
                )
            }
        }
    }
}
