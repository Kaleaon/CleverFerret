package com.universalmedialibrary.ui.media.screens

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.universalmedialibrary.ui.media.components.*
import com.universalmedialibrary.ui.media.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryTopBar(
    title: String,
    itemCount: Int,
    mediaType: MediaType,
    onBackClick: () -> Unit,
    onSearchClick: () -> Unit,
    onFilterClick: () -> Unit
) {
    Surface(
        color = MediaColors.BackgroundElevated,
        tonalElevation = MediaElevation.SM
    ) {
        Column {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = mediaType.icon,
                            contentDescription = "Media image",
                            tint = mediaType.color,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(MediaSpacing.SM))
                        Column {
                            Text(
                                text = title,
                                style = MediaTypography.TitleMedium,
                                color = MediaColors.TextPrimary
                            )
                            Text(
                                text = "$itemCount items",
                                style = MediaTypography.LabelSmall,
                                color = MediaColors.TextTertiary
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back",
                            tint = MediaColors.TextPrimary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onSearchClick) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = MediaColors.TextSecondary
                        )
                    }
                    IconButton(onClick = onFilterClick) {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = "Filter",
                            tint = MediaColors.TextSecondary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        }
    }
}

@Suppress("FunctionNaming", "LongParameterList", "LongMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContextualSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    capabilities: BulkActionCapability,
    onClearSelection: () -> Unit,
    onSelectAllClick: () -> Unit,
    onFavoriteClick: () -> Unit,
    onMarkCompletedClick: () -> Unit,
    onAddToCollectionClick: () -> Unit,
    onRemoveClick: () -> Unit
) {
    Surface(
        color = MediaColors.BackgroundElevated,
        tonalElevation = MediaElevation.MD
    ) {
        TopAppBar(
            title = {
                Text(
                    text = "$selectedCount selected",
                    style = MediaTypography.TitleMedium,
                    color = MediaColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            navigationIcon = {
                IconButton(onClick = onClearSelection) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear selection",
                        tint = MediaColors.TextPrimary
                    )
                }
            },
            actions = {
                SelectionActionIconButton(
                    icon = Icons.Default.SelectAll,
                    contentDescription = if (allSelected) "Deselect all" else "Select all",
                    tint = if (allSelected) MediaColors.AccentPrimary else MediaColors.TextPrimary,
                    onClick = onSelectAllClick
                )
                if (capabilities.canFavorite) {
                    SelectionActionIconButton(
                        icon = Icons.Default.FavoriteBorder,
                        contentDescription = "Favorite selected",
                        onClick = onFavoriteClick
                    )
                }
                if (capabilities.canMarkCompleted) {
                    SelectionActionIconButton(
                        icon = Icons.Default.CheckCircleOutline,
                        contentDescription = "Mark selected completed",
                        onClick = onMarkCompletedClick
                    )
                }
                if (capabilities.canAddToCollection) {
                    SelectionActionIconButton(
                        icon = Icons.Default.PlaylistAdd,
                        contentDescription = "Add selected to collection",
                        onClick = onAddToCollectionClick
                    )
                }
                if (capabilities.canRemove) {
                    SelectionActionIconButton(
                        icon = Icons.Default.DeleteOutline,
                        contentDescription = "Remove selected",
                        tint = MaterialTheme.colorScheme.error,
                        onClick = onRemoveClick
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent
            )
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SelectionActionIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color = MediaColors.TextPrimary,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint
        )
    }
}
