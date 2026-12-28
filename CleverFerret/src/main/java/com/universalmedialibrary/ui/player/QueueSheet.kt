package com.universalmedialibrary.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.universalmedialibrary.services.audio.AudioPlaybackManager.AudioQueueEntry
import com.universalmedialibrary.ui.media.theme.MediaElevation
import com.universalmedialibrary.ui.media.theme.MediaSizes
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import org.burnoutcrew.reorderable.ReorderableItem
import org.burnoutcrew.reorderable.detectReorder
import org.burnoutcrew.reorderable.detectReorderAfterLongPress
import org.burnoutcrew.reorderable.rememberReorderableLazyListState
import org.burnoutcrew.reorderable.reorderable

@Composable
internal fun QueueSheet(
    entries: List<AudioQueueEntry>,
    onPlay: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClose: () -> Unit
) {
    val reorderableState = rememberReorderableLazyListState(
        onMove = { from, to ->
            onMove(from.index, to.index)
        }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Play Queue", style = MaterialTheme.typography.titleMedium)
        if (entries.isEmpty()) {
            Text("Queue is empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LazyColumn(
                state = reorderableState.listState,
                modifier = Modifier.reorderable(reorderableState),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                    ReorderableItem(reorderableState, key = entry.id) { isDragging ->
                        val elevation by animateDpAsState(
                            targetValue = if (isDragging) {
                                MediaElevation.LG
                            } else if (entry.isCurrent) {
                                MediaElevation.MD
                            } else {
                                MediaElevation.None
                            },
                            label = "queueSheetElevation"
                        )
                        val accessibilityActions = buildList {
                            if (index > 0) {
                                add(CustomAccessibilityAction("Move Up") { onMove(index, index - 1); true })
                            }
                            if (index < entries.lastIndex) {
                                add(CustomAccessibilityAction("Move Down") { onMove(index, index + 1); true })
                            }
                            add(CustomAccessibilityAction("Remove") { onRemove(index); true })
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .detectReorderAfterLongPress(reorderableState)
                                .semantics { customActions = accessibilityActions },
                            shape = RoundedCornerShape(12.dp),
                            shadowElevation = elevation,
                            tonalElevation = if (entry.isCurrent) 4.dp else 0.dp,
                            color = if (entry.isCurrent) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DragHandle,
                                    contentDescription = "Drag to reorder",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(end = MediaSpacing.SM)
                                        .size(MediaSizes.IconMD)
                                        .detectReorder(reorderableState)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.title, style = MaterialTheme.typography.bodyLarge)
                                    if (entry.isCurrent) {
                                        Text(
                                            "Now playing",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    IconButton(onClick = { onPlay(index) }) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Play this track")
                                    }
                                    IconButton(onClick = { onRemove(index) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Button(
            onClick = onClose,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Close")
        }
    }
}
