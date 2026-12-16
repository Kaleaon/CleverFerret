@file:Suppress("FunctionNaming", "MatchingDeclarationName")

package com.universalmedialibrary.ui.modern.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import com.universalmedialibrary.data.preferences.ComicDoubleTapZoomPreset
import com.universalmedialibrary.data.preferences.ComicPreferences
import com.universalmedialibrary.data.preferences.ComicSpreadMode
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.reader.ComicSeriesIssue
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode

/**
 * Tabs available inside [ModernComicSettingsSheet].
 */
enum class ComicSettingsTab(val label: String) {
    LAYOUT("Layout"),
    ZOOM_AND_CROP("Zoom & Crop"),
    SERIES_QUEUE("Series Queue")
}

/**
 * State snapshot passed into the in-reader comic settings sheet.
 */
data class ComicSettingsSheetState(
    val readingMode: ReadingMode,
    val readingDirection: ReadingDirection,
    val defaultPreferences: ComicPreferences,
    val borderCropMode: ComicBorderCropMode = ComicBorderCropMode.OFF,
    val spreadMode: ComicSpreadMode = ComicSpreadMode.SINGLE_PAGE,
    val doubleTapZoomPreset: ComicDoubleTapZoomPreset = ComicDoubleTapZoomPreset.DETAIL_2_5X,
    val preExtractNextIssue: Boolean = true,
    val seriesQueue: List<ComicSeriesIssue> = emptyList(),
    val currentIssueIndex: Int = 0
)

/**
 * Callbacks emitted by [ModernComicSettingsSheet].
 */
data class ComicSettingsSheetCallbacks(
    val onSelectModeAndDirection: (ReadingMode, ReadingDirection) -> Unit,
    val onSelectBorderCropMode: (ComicBorderCropMode) -> Unit = {},
    val onSelectSpreadMode: (ComicSpreadMode) -> Unit = {},
    val onSelectDoubleTapZoomPreset: (ComicDoubleTapZoomPreset) -> Unit = {},
    val onTogglePreExtractNextIssue: (Boolean) -> Unit = {},
    val onSelectIssue: (ComicSeriesIssue) -> Unit = {},
    val onSaveAsDefault: (ReadingMode, ReadingDirection) -> Unit,
    val onDismiss: () -> Unit
)

/**
 * Tabbed in-reader settings sheet exposing Layout, Zoom & Crop, and Series Queue controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModernComicSettingsSheet(
    state: ComicSettingsSheetState,
    callbacks: ComicSettingsSheetCallbacks,
    initialTab: ComicSettingsTab = ComicSettingsTab.LAYOUT
) {
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }

    ModalBottomSheet(onDismissRequest = callbacks.onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CFSpacing.md, vertical = CFSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Text(
                text = "Comic Reader Controls",
                style = MaterialTheme.typography.headlineSmall
            )

            TabRow(selectedTabIndex = selectedTab.ordinal) {
                ComicSettingsTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        text = { Text(tab.label) }
                    )
                }
            }

            when (selectedTab) {
                ComicSettingsTab.LAYOUT -> LayoutTabContent(state, callbacks)
                ComicSettingsTab.ZOOM_AND_CROP -> ZoomAndCropTabContent(state, callbacks)
                ComicSettingsTab.SERIES_QUEUE -> SeriesQueueTabContent(state, callbacks)
            }

            Text(
                text = "Default: ${formatModeLabel(state.defaultPreferences.readingMode)}, " +
                    formatDirectionLabel(state.defaultPreferences.readingDirection),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SettingsSheetActions(
                onSaveAsDefault = { callbacks.onSaveAsDefault(state.readingMode, state.readingDirection) },
                onDismiss = callbacks.onDismiss
            )

            Spacer(modifier = Modifier.height(CFSpacing.md))
        }
    }
}

@Composable
private fun LayoutTabContent(
    state: ComicSettingsSheetState,
    callbacks: ComicSettingsSheetCallbacks
) {
    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.md)) {
        QuickModePresetsSection(
            readingMode = state.readingMode,
            readingDirection = state.readingDirection,
            onSelectModeAndDirection = callbacks.onSelectModeAndDirection
        )

        ReadingDirectionSection(
            readingMode = state.readingMode,
            readingDirection = state.readingDirection,
            onSelectDirection = { direction ->
                callbacks.onSelectModeAndDirection(state.readingMode, direction)
            }
        )

        SpreadModeSection(
            spreadMode = state.spreadMode,
            onSelectSpreadMode = callbacks.onSelectSpreadMode
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZoomAndCropTabContent(
    state: ComicSettingsSheetState,
    callbacks: ComicSettingsSheetCallbacks
) {
    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.md)) {
        Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)) {
            Text(
                text = "Border Cropping",
                style = MaterialTheme.typography.titleMedium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
            ) {
                ComicBorderCropMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.borderCropMode == mode,
                        onClick = { callbacks.onSelectBorderCropMode(mode) },
                        label = { Text(formatCropModeLabel(mode)) }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)) {
            Text(
                text = "Double-Tap Zoom Preset",
                style = MaterialTheme.typography.titleMedium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
            ) {
                ComicDoubleTapZoomPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.doubleTapZoomPreset == preset,
                        onClick = { callbacks.onSelectDoubleTapZoomPreset(preset) },
                        label = { Text("${preset.scale}x") }
                    )
                }
            }
        }

        PreExtractToggleRow(
            checked = state.preExtractNextIssue,
            onCheckedChange = callbacks.onTogglePreExtractNextIssue
        )
    }
}

@Composable
private fun PreExtractToggleRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Pre-extract Next Issue",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "Prepare the next chapter in the background within 3 pages of the end.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SeriesQueueTabContent(
    state: ComicSettingsSheetState,
    callbacks: ComicSettingsSheetCallbacks
) {
    if (state.seriesQueue.isEmpty()) {
        Text(
            text = "Single issue open. Add sibling CBZ/CBR issues to the same folder or series to enable continuous queue navigation.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .height(CFSpacing.posterMinWidth),
        verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
    ) {
        itemsIndexed(
            items = state.seriesQueue,
            key = { _, issue -> issue.issueId }
        ) { index, issue ->
            val isCurrent = index == state.currentIssueIndex
            val supporting = buildString {
                if (isCurrent) append("Now reading")
                else if (issue.isPreExtracted) append("Ready offline")
                else append("Queued")
                issue.pageCount?.let { count -> append(" · $count pages") }
            }
            ListItem(
                headlineContent = {
                    Text(
                        text = issue.title,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                },
                supportingContent = { Text(supporting) },
                trailingContent = {
                    if (isCurrent || issue.isPreExtracted) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = if (isCurrent) "Current Issue" else "Pre-extracted",
                            tint = if (isCurrent) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.secondary
                            }
                        )
                    }
                },
                modifier = Modifier.clickable {
                    callbacks.onSelectIssue(issue)
                    callbacks.onDismiss()
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickModePresetsSection(
    readingMode: ReadingMode,
    readingDirection: ReadingDirection,
    onSelectModeAndDirection: (ReadingMode, ReadingDirection) -> Unit
) {
    val isWebtoon = ComicViewerNavigation.resolveViewerStrategy(readingMode) == ComicViewerStrategy.WEBTOON
    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)) {
        Text(
            text = "Reading Mode",
            style = MaterialTheme.typography.titleMedium
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
        ) {
            FilterChip(
                selected = !isWebtoon && readingDirection == ReadingDirection.LEFT_TO_RIGHT,
                onClick = {
                    onSelectModeAndDirection(ReadingMode.PAGE_BY_PAGE, ReadingDirection.LEFT_TO_RIGHT)
                },
                label = { Text("Left-to-Right") }
            )
            FilterChip(
                selected = !isWebtoon && readingDirection == ReadingDirection.RIGHT_TO_LEFT,
                onClick = {
                    onSelectModeAndDirection(ReadingMode.PAGE_BY_PAGE, ReadingDirection.RIGHT_TO_LEFT)
                },
                label = { Text("Right-to-Left (Manga)") }
            )
            FilterChip(
                selected = isWebtoon,
                onClick = {
                    onSelectModeAndDirection(ReadingMode.WEBTOON, ReadingDirection.VERTICAL)
                },
                label = { Text("Webtoon") }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadingDirectionSection(
    readingMode: ReadingMode,
    readingDirection: ReadingDirection,
    onSelectDirection: (ReadingDirection) -> Unit
) {
    val isPaged = ComicViewerNavigation.resolveViewerStrategy(readingMode) == ComicViewerStrategy.PAGED
    if (!isPaged) return

    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)) {
        Text(
            text = "Paged Direction",
            style = MaterialTheme.typography.titleMedium
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
        ) {
            ReadingDirection.entries.forEach { direction ->
                FilterChip(
                    selected = readingDirection == direction,
                    onClick = { onSelectDirection(direction) },
                    label = { Text(formatDirectionLabel(direction)) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpreadModeSection(
    spreadMode: ComicSpreadMode,
    onSelectSpreadMode: (ComicSpreadMode) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)) {
        Text(
            text = "Dual-Page Spread",
            style = MaterialTheme.typography.titleMedium
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.xs)
        ) {
            ComicSpreadMode.entries.forEach { mode ->
                FilterChip(
                    selected = spreadMode == mode,
                    onClick = { onSelectSpreadMode(mode) },
                    label = { Text(formatSpreadModeLabel(mode)) }
                )
            }
        }
    }
}

@Composable
private fun SettingsSheetActions(
    onSaveAsDefault: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CFSpacing.sm)
    ) {
        OutlinedButton(
            onClick = onSaveAsDefault,
            modifier = Modifier.weight(1f)
        ) {
            Text("Save Default")
        }
        Button(
            onClick = onDismiss,
            modifier = Modifier.weight(1f)
        ) {
            Text("Done")
        }
    }
}

private fun formatModeLabel(mode: ReadingMode): String = when (mode) {
    ReadingMode.PAGE_BY_PAGE -> "Paged"
    ReadingMode.WEBTOON,
    ReadingMode.CONTINUOUS_VERTICAL -> "Webtoon"
    ReadingMode.CONTINUOUS_HORIZONTAL -> "Horizontal"
}

private fun formatDirectionLabel(direction: ReadingDirection): String = when (direction) {
    ReadingDirection.LEFT_TO_RIGHT -> "Left-to-Right"
    ReadingDirection.RIGHT_TO_LEFT -> "Right-to-Left"
    ReadingDirection.VERTICAL -> "Vertical"
}

private fun formatCropModeLabel(mode: ComicBorderCropMode): String = when (mode) {
    ComicBorderCropMode.OFF -> "Off"
    ComicBorderCropMode.AUTO -> "Auto"
    ComicBorderCropMode.WHITE_ONLY -> "White"
    ComicBorderCropMode.BLACK_ONLY -> "Black"
}

private fun formatSpreadModeLabel(mode: ComicSpreadMode): String = when (mode) {
    ComicSpreadMode.SINGLE_PAGE -> "Single Page"
    ComicSpreadMode.AUTO_LANDSCAPE -> "Auto Landscape"
    ComicSpreadMode.ALWAYS_DUAL -> "Always Dual"
}
