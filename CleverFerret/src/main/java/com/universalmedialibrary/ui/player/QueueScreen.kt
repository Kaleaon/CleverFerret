package com.universalmedialibrary.ui.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.services.audio.AudioPlaybackManager
import com.universalmedialibrary.ui.media.theme.MediaElevation
import com.universalmedialibrary.ui.media.theme.MediaSizes
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import dagger.hilt.android.lifecycle.HiltViewModel
import org.burnoutcrew.reorderable.ReorderableItem
import org.burnoutcrew.reorderable.detectReorder
import org.burnoutcrew.reorderable.detectReorderAfterLongPress
import org.burnoutcrew.reorderable.rememberReorderableLazyListState
import org.burnoutcrew.reorderable.reorderable
import javax.inject.Inject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    viewModel: QueueViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val reorderableState = rememberReorderableLazyListState(
        onMove = { from, to ->
            viewModel.moveItem(from.index, to.index)
        }
    )

    Scaffold(topBar = { TopAppBar(title = { Text("Up Next") }) }) { padding ->
        LazyColumn(
            state = reorderableState.listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .reorderable(reorderableState),
            contentPadding = PaddingValues(MediaSpacing.LG),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
        ) {
            itemsIndexed(state.queue, key = { _, entry -> entry.id }) { index, entry ->
                ReorderableItem(reorderableState, key = entry.id) { isDragging ->
                    val elevation by animateDpAsState(
                        targetValue = if (isDragging) MediaElevation.LG else MediaElevation.None,
                        label = "queueScreenElevation"
                    )
                    val accessibilityActions = buildList {
                        if (index > 0) {
                            add(CustomAccessibilityAction("Move Up") { viewModel.moveUp(index); true })
                        }
                        if (index < state.queue.lastIndex) {
                            add(CustomAccessibilityAction("Move Down") { viewModel.moveDown(index); true })
                        }
                        add(CustomAccessibilityAction("Remove") { viewModel.remove(index); true })
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .detectReorderAfterLongPress(reorderableState)
                            .semantics { customActions = accessibilityActions },
                        shadowElevation = elevation
                    ) {
                        ListItem(
                            modifier = Modifier.clickable { viewModel.playAt(index) },
                            headlineContent = { Text(entry.title) },
                            supportingContent = if (entry.isCurrent) {
                                { Text("Now playing", color = MaterialTheme.colorScheme.primary) }
                            } else {
                                null
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = Icons.Default.DragHandle,
                                    contentDescription = "Drag to reorder",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(MediaSizes.IconMD)
                                        .detectReorder(reorderableState)
                                )
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { viewModel.remove(index) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove")
                                    }
                                }
                            }
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@HiltViewModel
class QueueViewModel @Inject constructor(
    private val playback: AudioPlaybackManager
) : androidx.lifecycle.ViewModel() {
    val state = playback.state
    fun playAt(index: Int) { playback.playFromQueue(index) }
    fun moveItem(from: Int, to: Int) { playback.moveQueueItem(from, to) }
    fun moveUp(index: Int) { if (index > 0) playback.moveQueueItem(index, index - 1) }
    fun moveDown(index: Int) { if (index < state.value.queue.lastIndex) playback.moveQueueItem(index, index + 1) }
    fun remove(index: Int) { playback.removeFromQueue(index) }
}
