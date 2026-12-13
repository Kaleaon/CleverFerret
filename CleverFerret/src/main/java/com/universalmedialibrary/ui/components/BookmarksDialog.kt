package com.universalmedialibrary.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.ui.media.theme.MediaSizes
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BOOKMARK_LIST_MAX_HEIGHT = MediaSizes.CardXLarge

/**
 * Bookmarks Dialog
 *
 * Displays a list of bookmarks for a media item, allowing users to:
 * - Save a new timestamped bookmark with an optional note (when [onAddBookmark] is provided)
 * - Jump to a bookmark
 * - Delete bookmarks
 * - See bookmark details (title, description, date)
 *
 * @param bookmarks List of bookmarks
 * @param onBookmarkSelect Callback when a bookmark is selected
 * @param onBookmarkDelete Callback when delete is requested
 * @param onDismiss Callback when dialog is dismissed
 * @param onAddBookmark Optional callback to create a bookmark with an optional note
 */
@Suppress("FunctionNaming")
@Composable
fun BookmarksDialog(
    bookmarks: List<Bookmark>,
    onBookmarkSelect: (Bookmark) -> Unit,
    onBookmarkDelete: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
    onAddBookmark: ((String?) -> Unit)? = null
) {
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.Bookmark,
                contentDescription = "Bookmarks",
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { BookmarksDialogTitle(count = bookmarks.size) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)
            ) {
                if (onAddBookmark != null) {
                    AddBookmarkComposer(onAddBookmark = onAddBookmark)
                    HorizontalDivider()
                }
                if (bookmarks.isEmpty()) {
                    EmptyBookmarksPlaceholder()
                } else {
                    BookmarksList(
                        bookmarks = bookmarks,
                        dateFormat = dateFormat,
                        onBookmarkSelect = { bookmark ->
                            onBookmarkSelect(bookmark)
                            onDismiss()
                        },
                        onBookmarkDelete = onBookmarkDelete
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun BookmarksDialogTitle(count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Bookmarks",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            "$count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun AddBookmarkComposer(
    onAddBookmark: (String?) -> Unit
) {
    var noteText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        OutlinedTextField(
            value = noteText,
            onValueChange = { noteText = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Note (optional)") },
            placeholder = { Text("Add a note for this passage...") }
        )
        Button(
            onClick = {
                onAddBookmark(noteText.trim().takeIf { it.isNotEmpty() })
                noteText = ""
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.BookmarkAdd,
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(MediaSpacing.SM))
            Text("Add Bookmark")
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun EmptyBookmarksPlaceholder() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.Bookmark,
                contentDescription = "No bookmarks",
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            Text(
                "No bookmarks yet",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun BookmarksList(
    bookmarks: List<Bookmark>,
    dateFormat: SimpleDateFormat,
    onBookmarkSelect: (Bookmark) -> Unit,
    onBookmarkDelete: (Bookmark) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = BOOKMARK_LIST_MAX_HEIGHT),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(bookmarks, key = { it.bookmarkId }) { bookmark ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onBookmarkSelect(bookmark) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = bookmark.title ?: "Untitled Bookmark",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        if (bookmark.description?.isNotBlank() == true) {
                            Text(
                                text = bookmark.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = dateFormat.format(Date(bookmark.dateCreated)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onBookmarkDelete(bookmark) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete bookmark",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
