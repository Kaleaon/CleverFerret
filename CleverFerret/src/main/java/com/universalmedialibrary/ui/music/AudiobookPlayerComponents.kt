package com.universalmedialibrary.ui.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.universalmedialibrary.services.audiobook.AudioChapter
import com.universalmedialibrary.services.music.TrackInfo
import com.universalmedialibrary.ui.media.theme.MediaCorners
import com.universalmedialibrary.ui.media.theme.MediaSizes
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import com.universalmedialibrary.utils.media.formatAsMediaTime
import java.util.Locale

private const val CHAPTER_ROW_BG_ALPHA = 0.7f
private const val SKIP_BUTTON_BG_ALPHA = 0.65f
private const val ACTIVE_TILE_BG_ALPHA = 0.22f
private const val ACTIVE_CHAPTER_BG_ALPHA = 0.18f
private val REWIND_INTERVAL_PRESETS_SEC = listOf(5, 10, 15, 30, 45, 60)
private val FORWARD_INTERVAL_PRESETS_SEC = listOf(10, 15, 30, 45, 60, 90)

/**
 * Book title, author, and tappable active chapter row for audiobook playback mode.
 */
@Suppress("FunctionNaming")
@Composable
fun AudiobookTrackInfoSection(
    track: TrackInfo,
    activeChapter: AudioChapter?,
    activeChapterIndex: Int,
    onOpenChapters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MediaSpacing.XS)
    ) {
        Text(
            text = track.album?.takeIf { it.isNotBlank() } ?: track.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Text(
            text = track.artist?.takeIf { it.isNotBlank() } ?: "Unknown Author",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(MediaSpacing.XS))

        val chapterLabel = formatActiveChapterLabel(
            chapter = activeChapter,
            chapterIndex = activeChapterIndex,
            fallbackTitle = track.title
        )

        ActiveChapterPill(
            chapterLabel = chapterLabel,
            onClick = onOpenChapters
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ActiveChapterPill(
    chapterLabel: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MediaSizes.ButtonHeightLarge)
            .clip(RoundedCornerShape(MediaCorners.MD))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(MediaCorners.MD),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = CHAPTER_ROW_BG_ALPHA)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MediaSpacing.LG, vertical = MediaSpacing.MD),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Equalizer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MediaSizes.IconSM)
                )
                Text(
                    text = chapterLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Open chapters",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MediaSizes.IconSM)
            )
        }
    }
}

/**
 * Primary 5-button audiobook transport row:
 * Previous chapter, configurable skip backward, play/pause, configurable skip forward, next chapter.
 */
@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun AudiobookTransportControls(
    isPlaying: Boolean,
    skipBackwardSec: Int,
    skipForwardSec: Int,
    canSkipPreviousChapter: Boolean,
    canSkipNextChapter: Boolean,
    onPreviousChapter: () -> Unit,
    onSkipBackward: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipForward: () -> Unit,
    onNextChapter: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onPreviousChapter,
            enabled = canSkipPreviousChapter,
            modifier = Modifier.size(MediaSizes.ButtonHeightLarge)
        ) {
            Icon(
                imageVector = Icons.Default.SkipPrevious,
                contentDescription = "Previous chapter",
                modifier = Modifier.size(MediaSizes.IconLG)
            )
        }

        SkipIntervalCircleButton(
            label = "-${skipBackwardSec}s",
            contentDescription = "Rewind $skipBackwardSec seconds",
            onClick = onSkipBackward
        )

        FilledIconButton(
            onClick = onPlayPause,
            modifier = Modifier.size(MediaSizes.MiniPlayerHeight),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                modifier = Modifier.size(MediaSizes.IconLG)
            )
        }

        SkipIntervalCircleButton(
            label = "+${skipForwardSec}s",
            contentDescription = "Forward $skipForwardSec seconds",
            onClick = onSkipForward
        )

        IconButton(
            onClick = onNextChapter,
            enabled = canSkipNextChapter,
            modifier = Modifier.size(MediaSizes.ButtonHeightLarge)
        ) {
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = "Next chapter",
                modifier = Modifier.size(MediaSizes.IconLG)
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SkipIntervalCircleButton(
    label: String,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .size(MediaSizes.ButtonHeightXLarge)
            .clip(CircleShape)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = SKIP_BUTTON_BG_ALPHA)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Secondary 4-button audiobook utility bar:
 * Playback speed (with Saved indicator), Skip Silence toggle, Skip Intervals, and Sleep Timer.
 */
@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun AudiobookSecondaryControls(
    playbackSpeed: Float,
    hasSavedBookSpeed: Boolean,
    skipSilenceEnabled: Boolean,
    sleepTimerActive: Boolean,
    onSpeedClick: () -> Unit,
    onToggleSkipSilence: () -> Unit,
    onIntervalsClick: () -> Unit,
    onSleepTimerClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val speedFormatted = formatPlaybackSpeed(playbackSpeed)
    val speedLabel = if (hasSavedBookSpeed) "$speedFormatted · Saved" else speedFormatted

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AudiobookUtilityTile(
            icon = Icons.Default.Speed,
            label = speedLabel,
            isActive = hasSavedBookSpeed,
            onClick = onSpeedClick,
            modifier = Modifier.weight(1f)
        )
        AudiobookUtilityTile(
            icon = Icons.Default.GraphicEq,
            label = "Skip Silence",
            isActive = skipSilenceEnabled,
            onClick = onToggleSkipSilence,
            modifier = Modifier.weight(1f)
        )
        AudiobookUtilityTile(
            icon = Icons.Default.Tune,
            label = "Intervals",
            isActive = false,
            onClick = onIntervalsClick,
            modifier = Modifier.weight(1f)
        )
        AudiobookUtilityTile(
            icon = Icons.Default.Timer,
            label = "Sleep Timer",
            isActive = sleepTimerActive,
            onClick = onSleepTimerClick,
            modifier = Modifier.weight(1f)
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AudiobookUtilityTile(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = ACTIVE_TILE_BG_ALPHA)
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (isActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .heightIn(min = MediaSizes.ButtonHeightLarge)
            .clip(RoundedCornerShape(MediaCorners.MD))
            .semantics {
                selected = isActive
                role = Role.Button
            }
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(MediaCorners.MD),
        color = containerColor
    ) {
        Column(
            modifier = Modifier.padding(horizontal = MediaSpacing.XS, vertical = MediaSpacing.SM),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.XXS)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(MediaSizes.IconSM)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Modal bottom sheet listing all audiobook chapters with the active chapter highlighted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming")
@Composable
fun AudiobookChapterListSheet(
    chapters: List<AudioChapter>,
    activeChapterIndex: Int,
    onChapterSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MediaSpacing.LG)
                .padding(bottom = MediaSpacing.XL)
        ) {
            Text(
                text = "Chapters",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            if (chapters.isNotEmpty()) {
                Text(
                    text = "${chapters.size} ${if (chapters.size == 1) "chapter" else "chapters"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(MediaSpacing.MD))

            if (chapters.isEmpty()) {
                Text(
                    text = "No chapters available for this audiobook.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = MediaSpacing.LG)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = MediaSizes.HeroHeight),
                    verticalArrangement = Arrangement.spacedBy(MediaSpacing.XS)
                ) {
                    itemsIndexed(chapters) { index, chapter ->
                        AudiobookChapterRow(
                            chapter = chapter,
                            index = index,
                            isCurrent = index == activeChapterIndex,
                            showDivider = index < chapters.lastIndex,
                            onClick = {
                                onChapterSelected(index)
                                onDismiss()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AudiobookChapterRow(
    chapter: AudioChapter,
    index: Int,
    isCurrent: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    val itemContainerColor = if (isCurrent) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = ACTIVE_CHAPTER_BG_ALPHA)
    } else {
        Color.Transparent
    }

    ListItem(
        headlineContent = {
            Text(
                text = chapter.title,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                color = if (isCurrent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            val timestamp = chapter.startTimeMs.formatAsMediaTime()
            val supportText = if (chapter.durationMs > 0L) {
                "Chapter ${index + 1} · $timestamp · ${chapter.durationMs.formatAsMediaTime()}"
            } else {
                "Chapter ${index + 1} · $timestamp"
            }
            Text(
                text = supportText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        leadingContent = {
            Icon(
                imageVector = if (isCurrent) Icons.Default.Equalizer else Icons.Default.PlayArrow,
                contentDescription = if (isCurrent) "Current chapter" else "Play chapter",
                tint = if (isCurrent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        },
        colors = ListItemDefaults.colors(containerColor = itemContainerColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MediaCorners.MD))
            .clickable(onClick = onClick)
    )
    if (showDivider) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/**
 * Modal bottom sheet for editing rewind and forward skip intervals without leaving playback.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Suppress("FunctionNaming")
@Composable
fun SkipIntervalsBottomSheet(
    skipBackwardSec: Int,
    skipForwardSec: Int,
    onSkipBackwardSelected: (Int) -> Unit,
    onSkipForwardSelected: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MediaSpacing.XL)
                .padding(bottom = MediaSpacing.XL),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.LG)
        ) {
            Text(
                text = "Skip Intervals",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            SkipIntervalPresetGroup(
                title = "Rewind interval (-${skipBackwardSec}s)",
                presetsSec = REWIND_INTERVAL_PRESETS_SEC,
                selectedSec = skipBackwardSec,
                prefix = "-",
                onSelect = onSkipBackwardSelected
            )

            SkipIntervalPresetGroup(
                title = "Forward interval (+${skipForwardSec}s)",
                presetsSec = FORWARD_INTERVAL_PRESETS_SEC,
                selectedSec = skipForwardSec,
                prefix = "+",
                onSelect = onSkipForwardSelected
            )

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Done")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("FunctionNaming")
@Composable
private fun SkipIntervalPresetGroup(
    title: String,
    presetsSec: List<Int>,
    selectedSec: Int,
    prefix: String,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.XS)
        ) {
            presetsSec.forEach { seconds ->
                FilterChip(
                    selected = selectedSec == seconds,
                    onClick = { onSelect(seconds) },
                    label = { Text("$prefix${seconds}s") }
                )
            }
        }
    }
}

private fun formatActiveChapterLabel(
    chapter: AudioChapter?,
    chapterIndex: Int,
    fallbackTitle: String
): String {
    val rawTitle = chapter?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
    return if (rawTitle.startsWith("Chapter", ignoreCase = true)) {
        rawTitle
    } else {
        "Chapter ${chapterIndex + 1} · $rawTitle"
    }
}

private fun formatPlaybackSpeed(speed: Float): String {
    val formatted = String.format(Locale.US, "%.2f", speed)
        .trimEnd('0')
        .trimEnd('.')
    return "${formatted}x"
}
