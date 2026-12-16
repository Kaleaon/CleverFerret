package com.universalmedialibrary.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.universalmedialibrary.data.local.entity.AnnotationColor
import com.universalmedialibrary.services.reader.PdfOutlineItem
import com.universalmedialibrary.ui.components.AppElevation
import com.universalmedialibrary.ui.components.AppSizes
import com.universalmedialibrary.ui.components.AppSpacing

private val EDITABLE_ANNOTATION_COLORS = listOf(
    AnnotationColor.YELLOW,
    AnnotationColor.GREEN,
    AnnotationColor.BLUE,
    AnnotationColor.RED,
    AnnotationColor.PURPLE,
    AnnotationColor.ORANGE
)

private val COLOR_SWATCH_SIZE = AppSizes.IconLarge
private val COLOR_SWATCH_BORDER = AppElevation.Small
private val OUTLINE_INDENT_STEP = AppSpacing.Medium
private const val MAX_OUTLINE_INDENT_LEVEL = 5

@Suppress("FunctionNaming")
@Composable
fun PdfNoteEditorDialog(
    initialText: String = "",
    title: String = "Add Note",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var noteText by remember(initialText) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                label = { Text("Note") },
                placeholder = { Text("Enter your note...") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 6
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(noteText.trim()) },
                enabled = noteText.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Suppress("FunctionNaming", "LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfAnnotationEditSheet(
    annotation: Annotation,
    onSave: (Annotation) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var contentText by remember(annotation.id) { mutableStateOf(annotation.content) }
    var selectedColor by remember(annotation.id) { mutableStateOf(annotation.color.toAnnotationColor()) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.Large, vertical = AppSpacing.Medium)
        ) {
            Text(
                text = "Edit ${annotation.type.name.lowercase().replaceFirstChar { it.uppercase() }}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Page ${annotation.pageNumber}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(AppSpacing.Medium))

            OutlinedTextField(
                value = contentText,
                onValueChange = { contentText = it },
                label = { Text("Note / Label") },
                placeholder = { Text("Add a note for this annotation...") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 5
            )

            Spacer(modifier = Modifier.height(AppSpacing.Medium))

            Text(
                text = "Color",
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(AppSpacing.Small))
            Row(
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EDITABLE_ANNOTATION_COLORS.forEach { colorOption ->
                    val swatchColor = colorOption.toComposeColor()
                    val isSelected = selectedColor == colorOption
                    Box(
                        modifier = Modifier
                            .size(COLOR_SWATCH_SIZE)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = COLOR_SWATCH_BORDER,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                shape = CircleShape
                            )
                            .clickable { selectedColor = colorOption },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = colorOption.name,
                                tint = Color.Black
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(AppSpacing.Large))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        onDelete(annotation.id)
                        onDismiss()
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.size(AppSpacing.Small))
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small)) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            onSave(
                                annotation.copy(
                                    content = contentText.trim(),
                                    color = selectedColor.toComposeColor()
                                )
                            )
                            onDismiss()
                        }
                    ) {
                        Text("Save")
                    }
                }
            }

            Spacer(modifier = Modifier.height(AppSpacing.Large))
        }
    }
}

private data class VisibleOutlineEntry(
    val key: String,
    val item: PdfOutlineItem,
    val hasChildren: Boolean,
    val isExpanded: Boolean
)

private fun flattenVisibleOutline(
    items: List<PdfOutlineItem>,
    expandedKeys: Map<String, Boolean>,
    prefix: String = ""
): List<VisibleOutlineEntry> {
    val result = mutableListOf<VisibleOutlineEntry>()
    items.forEachIndexed { index, item ->
        val key = if (prefix.isEmpty()) "$index" else "$prefix.$index"
        val hasChildren = item.children.isNotEmpty()
        val isExpanded = expandedKeys[key] ?: false
        result.add(VisibleOutlineEntry(key, item, hasChildren, isExpanded))
        if (hasChildren && isExpanded) {
            result.addAll(flattenVisibleOutline(item.children, expandedKeys, key))
        }
    }
    return result
}

@Suppress("FunctionNaming", "LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PDFOutlineBottomSheet(
    outline: List<PdfOutlineItem>,
    currentPage: Int,
    onItemClick: (PdfOutlineItem) -> Unit,
    onDismiss: () -> Unit
) {
    val expandedKeys = remember { mutableStateMapOf<String, Boolean>() }
    val visibleEntries = flattenVisibleOutline(outline, expandedKeys)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.Large, vertical = AppSpacing.Medium)
        ) {
            Text(
                text = "Table of Contents",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(AppSpacing.ListItemVerticalPadding))

            if (outline.isEmpty()) {
                Text(
                    text = "This PDF does not contain a table of contents.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = AppSpacing.Medium)
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(visibleEntries, key = { it.key }) { entry ->
                        val indent = OUTLINE_INDENT_STEP * entry.item.level.coerceAtMost(MAX_OUTLINE_INDENT_LEVEL)
                        val isCurrent = entry.item.pageNumber == currentPage
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = entry.item.title,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isCurrent) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            },
                            leadingContent = if (entry.hasChildren) {
                                {
                                    IconButton(
                                        onClick = {
                                            expandedKeys[entry.key] = !entry.isExpanded
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (entry.isExpanded) {
                                                Icons.Default.ExpandLess
                                            } else {
                                                Icons.Default.ExpandMore
                                            },
                                            contentDescription = if (entry.isExpanded) "Collapse" else "Expand"
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            trailingContent = {
                                Text(
                                    text = "p. ${entry.item.pageNumber}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            modifier = Modifier
                                .padding(start = indent)
                                .clickable { onItemClick(entry.item) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(AppSpacing.Large))
        }
    }
}
