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
import com.universalmedialibrary.ui.modern.theme.CFSpacing

data class LibraryMediaTypeOption(
    val routeType: String,
    val label: String,
    val mediaType: MediaType
)

data class LibraryCollectionOption(
    val id: Long,
    val name: String
)

/**
 * Clean Media-Centric Library Screen
 * 
 * A unified library screen that adapts to all media types:
 * - Books, Audiobooks, Comics
 * - Music (Albums, Artists, Tracks)
 * - Movies, TV Shows
 * - Podcasts
 * - Web Fiction / Fanfiction
 * - Documents
 * 
 * Features:
 * - Multiple view modes (grid, list, compact)
 * - Sorting and filtering
 * - Search within library
 * - Quick filters (unread, in progress, favorites)
 * - Bulk selection and actions
 */

@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaLibraryScreen(
    state: LibraryScreenState,
    mediaTypeOptions: List<LibraryMediaTypeOption> = emptyList(),
    currentMediaTypeRoute: String = "",
    onMediaTypeSelected: (String) -> Unit = {},
    onItemClick: (MediaItem) -> Unit,
    onBackClick: () -> Unit,
    onSearchClick: () -> Unit,
    onFilterChange: (LibraryFilter) -> Unit,
    onSortChange: (LibrarySortOption) -> Unit,
    onViewModeChange: (LibraryViewMode) -> Unit,
    onRefresh: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit = {},
    onToggleItemSelection: (MediaItem) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onBulkFavorite: () -> Unit = {},
    onBulkMarkCompleted: () -> Unit = {},
    onBulkAddToCollection: (Long) -> Unit = {},
    onBulkRemove: () -> Unit = {},
    onImportFolder: (() -> Unit)? = null,
    onConnectServer: (() -> Unit)? = null,
    onRestoreBackup: (() -> Unit)? = null,
    onScanStorage: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showSortMenu by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showCollectionPicker by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }

    val handleItemClick: (MediaItem) -> Unit = { item ->
        if (state.isSelectionMode) {
            onToggleItemSelection(item)
        } else {
            onItemClick(item)
        }
    }

    Scaffold(
        modifier = modifier.background(MediaColors.Background),
        containerColor = MediaColors.Background,
        topBar = {
            if (state.isSelectionMode) {
                ContextualSelectionTopBar(
                    selectedCount = state.selectedItemIds.size,
                    allSelected = state.allSelected,
                    capabilities = state.bulkActionCapability,
                    onClearSelection = onClearSelection,
                    onSelectAllClick = {
                        if (state.allSelected) {
                            onClearSelection()
                        } else {
                            onSelectAll()
                        }
                    },
                    onFavoriteClick = onBulkFavorite,
                    onMarkCompletedClick = onBulkMarkCompleted,
                    onAddToCollectionClick = { showCollectionPicker = true },
                    onRemoveClick = { showDeleteConfirmation = true }
                )
            } else {
                LibraryTopBar(
                    title = state.libraryTitle,
                    itemCount = state.totalItems,
                    mediaType = state.mediaType,
                    onBackClick = onBackClick,
                    onSearchClick = onSearchClick,
                    onFilterClick = { showFilterSheet = true }
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            MediaTypeChipsRow(
                mediaTypeOptions = mediaTypeOptions,
                currentMediaTypeRoute = currentMediaTypeRoute,
                onMediaTypeSelected = onMediaTypeSelected
            )

            // Quick filters row
            QuickFiltersRow(
                currentFilter = state.currentFilter,
                onFilterChange = onFilterChange,
                mediaType = state.mediaType
            )
            
            // Sort and view controls
            SortAndViewControls(
                currentSort = state.sortOption,
                currentViewMode = state.viewMode,
                onSortClick = { showSortMenu = true },
                onViewModeChange = onViewModeChange
            )
            
            // Content
            when {
                state.isLoading -> {
                    LibraryLoadingState(viewMode = state.viewMode)
                }
                state.items.isEmpty() -> {
                    LibraryEmptyState(
                        mediaType = state.mediaType,
                        hasFilter = state.currentFilter != LibraryFilter.ALL,
                        onClearFilters = { onFilterChange(LibraryFilter.ALL) },
                        onImportFolder = onImportFolder,
                        onConnectServer = onConnectServer,
                        onRestoreBackup = onRestoreBackup,
                        onScanStorage = onScanStorage
                    )
                }
                else -> {
                    LibraryContent(
                        items = state.items,
                        viewMode = state.viewMode,
                        mediaType = state.mediaType,
                        isSelectionMode = state.isSelectionMode,
                        selectedItemIds = state.selectedItemIds,
                        onItemClick = handleItemClick,
                        onItemLongClick = onItemLongClick
                    )
                }
            }
        }
        
        // Sort menu dropdown
        DropdownMenu(
            expanded = showSortMenu,
            onDismissRequest = { showSortMenu = false }
        ) {
            LibrarySortOption.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.sortOption == option) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Media image",
                                    tint = MediaColors.AccentPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(MediaSpacing.SM))
                            }
                            Text(
                                text = option.displayName,
                                color = if (state.sortOption == option) 
                                    MediaColors.AccentPrimary 
                                else 
                                    MediaColors.TextPrimary
                            )
                        }
                    },
                    onClick = {
                        onSortChange(option)
                        showSortMenu = false
                    }
                )
            }
        }
        
        // Filter bottom sheet
        if (showFilterSheet) {
            FilterBottomSheet(
                currentFilter = state.currentFilter,
                availableFilters = state.availableFilters,
                onFilterChange = {
                    onFilterChange(it)
                    showFilterSheet = false
                },
                onDismiss = { showFilterSheet = false }
            )
        }

        // Collection picker dialog
        if (showCollectionPicker && state.bulkActionCapability.canAddToCollection) {
            CollectionPickerDialog(
                collections = state.availableCollections,
                selectedCount = state.selectedItemIds.size,
                onSelectCollection = { collectionId ->
                    onBulkAddToCollection(collectionId)
                    showCollectionPicker = false
                },
                onDismiss = { showCollectionPicker = false }
            )
        }

        // Bulk delete confirmation dialog
        if (showDeleteConfirmation && state.bulkActionCapability.canRemove) {
            BulkRemoveConfirmationDialog(
                selectedCount = state.selectedItemIds.size,
                onConfirm = {
                    onBulkRemove()
                    showDeleteConfirmation = false
                },
                onDismiss = { showDeleteConfirmation = false }
            )
        }
    }
}

@Composable
private fun MediaTypeChipsRow(
    mediaTypeOptions: List<LibraryMediaTypeOption>,
    currentMediaTypeRoute: String,
    onMediaTypeSelected: (String) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MediaSpacing.SM),
        contentPadding = PaddingValues(horizontal = MediaSpacing.ScreenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        items(mediaTypeOptions) { option ->
            val selected = currentMediaTypeRoute == option.routeType
            FilterChip(
                selected = selected,
                onClick = { onMediaTypeSelected(option.routeType) },
                label = { Text(option.label) },
                leadingIcon = {
                    Icon(
                        imageVector = option.mediaType.icon,
                        contentDescription = option.label,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.semantics {
                    contentDescription = "Library type ${option.label}"
                }
            )
        }
    }
}

// =============================================================================
// TOP BAR
// =============================================================================


// =============================================================================
// QUICK FILTERS
// =============================================================================



// =============================================================================
// SORT AND VIEW CONTROLS
// =============================================================================


// =============================================================================
// LIBRARY CONTENT
// =============================================================================

@Composable
private fun LibraryContent(
    items: List<MediaItem>,
    viewMode: LibraryViewMode,
    mediaType: MediaType,
    isSelectionMode: Boolean,
    selectedItemIds: Set<String>,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit
) {
    when (viewMode) {
        LibraryViewMode.GRID -> {
            LibraryGridView(
                items = items,
                mediaType = mediaType,
                isSelectionMode = isSelectionMode,
                selectedItemIds = selectedItemIds,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick
            )
        }
        LibraryViewMode.LIST -> {
            LibraryListView(
                items = items,
                isSelectionMode = isSelectionMode,
                selectedItemIds = selectedItemIds,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick
            )
        }
        LibraryViewMode.COMPACT -> {
            LibraryCompactView(
                items = items,
                isSelectionMode = isSelectionMode,
                selectedItemIds = selectedItemIds,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick
            )
        }
    }
}

@Composable
private fun LibraryGridView(
    items: List<MediaItem>,
    mediaType: MediaType,
    isSelectionMode: Boolean,
    selectedItemIds: Set<String>,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit
) {
    val minSize = when (mediaType) {
        MediaType.MUSIC, MediaType.PODCAST, MediaType.RADIO -> CFSpacing.squareCardMinWidth
        else -> CFSpacing.posterMinWidth
    }
    
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = minSize),
        contentPadding = PaddingValues(MediaSpacing.ScreenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
        verticalArrangement = Arrangement.spacedBy(MediaSpacing.LG),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.id }) { item ->
            val isSelected = item.id in selectedItemIds
            SelectableGridCardWrapper(
                isSelectionMode = isSelectionMode,
                isSelected = isSelected
            ) {
                when (mediaType) {
                    MediaType.MUSIC, MediaType.PODCAST, MediaType.RADIO -> {
                        MediaSquareCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                            size = 120.dp
                        )
                    }
                    else -> {
                        MediaPosterCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                            width = 110.dp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableGridCardWrapper(
    isSelectionMode: Boolean,
    isSelected: Boolean,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(MediaCorners.Card))
            .then(
                if (isSelected) {
                    Modifier.border(
                        width = MediaSpacing.XXS,
                        color = MediaColors.AccentPrimary,
                        shape = RoundedCornerShape(MediaCorners.Card)
                    )
                } else {
                    Modifier
                }
            )
    ) {
        content()
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(MediaSpacing.XS)
                    .size(MediaSizes.IconMD)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) MediaColors.AccentPrimary
                        else Color.Black.copy(alpha = 0.55f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.Check else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = Color.White,
                    modifier = Modifier.size(MediaSizes.IconXS)
                )
            }
        }
    }
}

@Composable
private fun LibraryListView(
    items: List<MediaItem>,
    isSelectionMode: Boolean,
    selectedItemIds: Set<String>,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(vertical = MediaSpacing.SM),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.id }) { item ->
            LibraryListItem(
                item = item,
                onClick = { onItemClick(item) },
                onLongClick = { onItemLongClick(item) },
                isSelected = item.id in selectedItemIds,
                selectionMode = isSelectionMode
            )
        }
    }
}


@Composable
private fun LibraryCompactView(
    items: List<MediaItem>,
    isSelectionMode: Boolean,
    selectedItemIds: Set<String>,
    onItemClick: (MediaItem) -> Unit,
    onItemLongClick: (MediaItem) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(vertical = MediaSpacing.SM),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.id }) { item ->
            val isSelected = item.id in selectedItemIds
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isSelected) MediaColors.AccentPrimary.copy(alpha = 0.14f)
                        else Color.Transparent
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MediaListItem(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                    modifier = Modifier.weight(1f),
                    showImage = true,
                    showProgress = true
                )
                if (isSelectionMode) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selected" else "Not selected",
                        tint = if (isSelected) MediaColors.AccentPrimary else MediaColors.TextTertiary,
                        modifier = Modifier.padding(end = MediaSpacing.MD)
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectionPickerDialog(
    collections: List<LibraryCollectionOption>,
    selectedCount: Int,
    onSelectCollection: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Add $selectedCount items to collection",
                style = MediaTypography.TitleMedium
            )
        },
        text = {
            if (collections.isEmpty()) {
                Text(
                    text = "No collections available yet. Create a collection first.",
                    style = MediaTypography.BodyMedium,
                    color = MediaColors.TextSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(MediaSpacing.XS)) {
                    collections.forEach { collection ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(MediaCorners.SM))
                                .clickable { onSelectCollection(collection.id) },
                            color = MediaColors.BackgroundSurface
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(MediaSpacing.MD),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CollectionsBookmark,
                                    contentDescription = null,
                                    tint = MediaColors.AccentPrimary,
                                    modifier = Modifier.size(MediaSizes.IconSM)
                                )
                                Spacer(modifier = Modifier.width(MediaSpacing.SM))
                                Text(
                                    text = collection.name,
                                    style = MediaTypography.BodyMedium,
                                    color = MediaColors.TextPrimary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun BulkRemoveConfirmationDialog(
    selectedCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove selected items?") },
        text = {
            val pluralSuffix = if (selectedCount == 1) "" else "s"
            Text(
                text = "Remove $selectedCount selected item$pluralSuffix from your library? " +
                    "This action cannot be undone."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = "Remove",
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

// =============================================================================
// LOADING & EMPTY STATES
// =============================================================================

@Composable
private fun LibraryLoadingState(viewMode: LibraryViewMode) {
    when (viewMode) {
        LibraryViewMode.GRID -> {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = CFSpacing.posterMinWidth),
                contentPadding = PaddingValues(MediaSpacing.ScreenHorizontal),
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.LG),
                modifier = Modifier.fillMaxSize()
            ) {
                items(12) {
                    MediaPosterCardSkeleton(width = 110.dp)
                }
            }
        }
        else -> {
            LazyColumn(
                contentPadding = PaddingValues(MediaSpacing.ScreenHorizontal),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
                modifier = Modifier.fillMaxSize()
            ) {
                items(8) {
                    ListItemSkeleton()
                }
            }
        }
    }
}

@Composable
private fun ListItemSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MediaSpacing.SM),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(72.dp, 108.dp)
                .clip(RoundedCornerShape(MediaCorners.SM))
                .background(MediaColors.BackgroundElevated)
        )
        
        Spacer(modifier = Modifier.width(MediaSpacing.MD))
        
        Column(modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .height(16.dp)
                    .clip(RoundedCornerShape(MediaCorners.XS))
                    .background(MediaColors.BackgroundElevated)
            )
            
            Spacer(modifier = Modifier.height(MediaSpacing.SM))
            
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(MediaCorners.XS))
                    .background(MediaColors.BackgroundElevated)
            )
        }
    }
}


// =============================================================================
// FILTER BOTTOM SHEET
// =============================================================================


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlowRowWrapper(
    horizontalArrangement: Arrangement.Horizontal,
    verticalArrangement: Arrangement.Vertical,
    content: @Composable () -> Unit
) {
    // Use official Material3 FlowRow for proper wrapping behavior
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = verticalArrangement,
        modifier = Modifier.fillMaxWidth()
    ) {
        content()
    }
}

// =============================================================================
// DATA MODELS
// =============================================================================

data class BulkActionCapability(
    val canFavorite: Boolean = true,
    val canMarkCompleted: Boolean = true,
    val canAddToCollection: Boolean = true,
    val canRemove: Boolean = true
) {
    companion object {
        val ALL = BulkActionCapability()
        val NONE = BulkActionCapability(
            canFavorite = false,
            canMarkCompleted = false,
            canAddToCollection = false,
            canRemove = false
        )
    }
}

data class LibraryScreenState(
    val libraryTitle: String,
    val mediaType: MediaType,
    val items: List<MediaItem> = emptyList(),
    val totalItems: Int = 0,
    val currentFilter: LibraryFilter = LibraryFilter.ALL,
    val sortOption: LibrarySortOption = LibrarySortOption.RECENTLY_ADDED,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val availableFilters: List<LibraryFilterGroup> = emptyList(),
    val isLoading: Boolean = false,
    val isSelectionMode: Boolean = false,
    val selectedItemIds: Set<String> = emptySet(),
    val availableCollections: List<LibraryCollectionOption> = emptyList(),
    val bulkActionCapability: BulkActionCapability = BulkActionCapability.ALL
) {
    val allSelected: Boolean
        get() = items.isNotEmpty() && items.all { it.id in selectedItemIds }
}

enum class LibraryFilter(val displayName: String) {
    ALL("All"),
    UNREAD("Unread"),
    UNPLAYED("Unplayed"),
    UNWATCHED("Unwatched"),
    IN_PROGRESS("In Progress"),
    COMPLETED("Completed"),
    FAVORITES("Favorites"),
    RECENT("Recent"),
    RECENTLY_PLAYED("Recently Played"),
    DOWNLOADED("Downloaded")
}

enum class LibrarySortOption(val displayName: String) {
    RECENTLY_ADDED("Recently Added"),
    TITLE("Title"),
    AUTHOR("Author/Artist"),
    RATING("Rating"),
    YEAR("Year"),
    PROGRESS("Progress"),
    DURATION("Duration"),
    DATE_READ("Date Read")
}

enum class LibraryViewMode(val icon: ImageVector) {
    GRID(Icons.Default.GridView),
    LIST(Icons.Default.ViewList),
    COMPACT(Icons.Default.ViewHeadline)
}

data class LibraryFilterGroup(
    val title: String,
    val filters: List<LibraryFilter>
)
