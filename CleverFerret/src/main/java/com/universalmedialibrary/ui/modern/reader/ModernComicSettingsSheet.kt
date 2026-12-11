@file:Suppress("FunctionNaming", "MatchingDeclarationName")

package com.universalmedialibrary.ui.modern.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.universalmedialibrary.data.preferences.ComicPreferences
import com.universalmedialibrary.ui.modern.theme.CFSpacing
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import com.universalmedialibrary.ui.viewer.common.ReadingMode

/**
 * State snapshot passed into the in-reader comic settings sheet.
 */
data class ComicSettingsSheetState(
    val readingMode: ReadingMode,
    val readingDirection: ReadingDirection,
    val defaultPreferences: ComicPreferences
)

/**
 * In-reader settings sheet for switching comic reading modes and directions.
 * Displays stored defaults from ReadiumPreferencesStore.comicPreferences.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModernComicSettingsSheet(
    state: ComicSettingsSheetState,
    onSelectModeAndDirection: (ReadingMode, ReadingDirection) -> Unit,
    onSaveAsDefault: (ReadingMode, ReadingDirection) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CFSpacing.md, vertical = CFSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CFSpacing.md)
        ) {
            Text(
                text = "Comic Reader Settings",
                style = MaterialTheme.typography.headlineSmall
            )

            QuickModePresetsSection(
                readingMode = state.readingMode,
                readingDirection = state.readingDirection,
                onSelectModeAndDirection = onSelectModeAndDirection
            )

            ReadingDirectionSection(
                readingMode = state.readingMode,
                readingDirection = state.readingDirection,
                onSelectDirection = { direction ->
                    onSelectModeAndDirection(state.readingMode, direction)
                }
            )

            Text(
                text = "Default: ${formatModeLabel(state.defaultPreferences.readingMode)}, " +
                    formatDirectionLabel(state.defaultPreferences.readingDirection),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SettingsSheetActions(
                onSaveAsDefault = { onSaveAsDefault(state.readingMode, state.readingDirection) },
                onDismiss = onDismiss
            )

            Spacer(modifier = Modifier.height(CFSpacing.md))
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
