@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.media.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.universalmedialibrary.data.MediaType
import com.universalmedialibrary.data.MediaTypeCategory
import com.universalmedialibrary.data.getDisplayName
import com.universalmedialibrary.data.local.entity.DownloadedStory
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.toMediaTypeOrUnknown
import com.universalmedialibrary.services.search.EngineSearchResult
import com.universalmedialibrary.ui.components.AppCornerRadius
import com.universalmedialibrary.ui.components.AppSizes
import com.universalmedialibrary.ui.components.AppSpacing
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import com.universalmedialibrary.ui.media.viewmodels.UniversalSearchAndDiscoveryUiState
import com.universalmedialibrary.ui.media.viewmodels.UniversalSearchViewModel

private const val MAX_DISPLAYED_TAGS = 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UniversalSearchAndDiscoveryScreen(
    navController: NavController? = null,
    viewModel: UniversalSearchViewModel = hiltViewModel(),
    onBackClick: (() -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val mediaTypes = remember { MediaTypeCategory.discoveryCategories }

    Scaffold(
        topBar = {
            DiscoveryTopBar(
                uiState = uiState,
                showBack = navController != null || onBackClick != null,
                onBack = { onBackClick?.invoke() ?: navController?.popBackStack() },
                onClearAll = viewModel::clearAll
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            DiscoverySearchBar(
                query = uiState.query,
                onQueryChange = viewModel::updateQuery
            )
            DiscoveryCategoryRow(
                categories = mediaTypes,
                selectedType = uiState.selectedType,
                onSelectType = viewModel::selectType
            )
            DiscoveryTagSection(
                selectedTags = uiState.selectedTags,
                popularTags = uiState.popularTags,
                onToggleTag = viewModel::toggleTag,
                onClearTags = viewModel::clearTags
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = AppSpacing.Small))
            DiscoveryResultsContent(
                uiState = uiState,
                onLibraryItemClick = { item ->
                    val routeSegment = MediaRoutes.routeNameForMediaType(item.mediaType)
                    navController?.navigate(MediaRoutes.mediaDetailRoute(routeSegment, item.itemId.toString()))
                },
                onStoryClick = { story ->
                    navController?.navigate(MediaRoutes.readerRoute("webfiction", story.id))
                },
                onTagClick = { tag -> viewModel.toggleTag(tag.name) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoveryTopBar(
    uiState: UniversalSearchAndDiscoveryUiState,
    showBack: Boolean,
    onBack: () -> Unit,
    onClearAll: () -> Unit
) {
    TopAppBar(
        title = { Text("Universal Search & Discovery", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (showBack) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        },
        actions = {
            val hasFilters = uiState.query.isNotEmpty() ||
                uiState.selectedTags.isNotEmpty() ||
                uiState.selectedType != MediaTypeCategory.ALL
            if (hasFilters) {
                IconButton(onClick = onClearAll) {
                    Icon(Icons.Default.FilterAltOff, contentDescription = "Clear Filters")
                }
            }
        }
    )
}

@Composable
private fun DiscoverySearchBar(
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppSpacing.Medium, vertical = AppSpacing.Small),
        placeholder = { Text("Search library...") },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Clear, contentDescription = "Clear")
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(AppCornerRadius.Full)
    )
}

@Composable
private fun DiscoveryCategoryRow(
    categories: List<Pair<String, String>>,
    selectedType: String,
    onSelectType: (String) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = AppSpacing.Medium, vertical = AppSpacing.ExtraSmall),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small)
    ) {
        items(categories, key = { it.first }) { (key, label) ->
            val selected = selectedType == key
            FilterChip(
                selected = selected,
                onClick = { onSelectType(key) },
                label = { Text(label) },
                leadingIcon = if (selected) {
                    {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(AppSizes.IconSmall)
                        )
                    }
                } else {
                    null
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryTagSection(
    selectedTags: Set<String>,
    popularTags: List<UnifiedTag>,
    onToggleTag: (String) -> Unit,
    onClearTags: () -> Unit
) {
    if (popularTags.isEmpty() && selectedTags.isEmpty()) return

    val displayedTags = remember(selectedTags, popularTags) {
        val selectedOrdered = selectedTags.toList()
        val selectedLower = selectedOrdered.map { it.lowercase() }.toSet()
        val remainingPopular = popularTags
            .map { it.name }
            .filter { it.lowercase() !in selectedLower }
        (selectedOrdered + remainingPopular).take(MAX_DISPLAYED_TAGS)
    }

    Column(
        modifier = Modifier.padding(horizontal = AppSpacing.Medium, vertical = AppSpacing.ExtraSmall)
    ) {
        if (selectedTags.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Active Tags (${selectedTags.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onClearTags) {
                    Text("Clear Tags", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ExtraSmall)
        ) {
            displayedTags.forEach { tagName ->
                val isSelected = selectedTags.any { it.equals(tagName, ignoreCase = true) }
                FilterChip(
                    selected = isSelected,
                    onClick = { onToggleTag(tagName) },
                    label = { Text("#$tagName") },
                    shape = RoundedCornerShape(AppCornerRadius.Full),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        }
    }
}

@Composable
private fun DiscoveryResultsContent(
    uiState: UniversalSearchAndDiscoveryUiState,
    onLibraryItemClick: (EngineSearchResult) -> Unit,
    onStoryClick: (DownloadedStory) -> Unit,
    onTagClick: (UnifiedTag) -> Unit
) {
    if (uiState.isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val isEmpty = uiState.libraryResults.isEmpty() &&
        uiState.storyResults.isEmpty() &&
        uiState.tagResults.isEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = AppSpacing.Medium, vertical = AppSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
    ) {
        if (uiState.libraryResults.isNotEmpty()) {
            item(key = "header_library") {
                SectionHeading("Library Media (${uiState.libraryResults.size})")
            }
            items(uiState.libraryResults, key = { "media_${it.itemSource}_${it.itemId}" }) { item ->
                LibraryResultCard(item = item, onClick = { onLibraryItemClick(item) })
            }
        }

        if (uiState.storyResults.isNotEmpty()) {
            item(key = "header_stories") {
                SectionHeading("Web Fiction Stories (${uiState.storyResults.size})")
            }
            items(uiState.storyResults, key = { "story_${it.id}" }) { story ->
                WebFictionStoryCard(story = story, onClick = { onStoryClick(story) })
            }
        }

        if (uiState.tagResults.isNotEmpty()) {
            item(key = "header_tags") {
                SectionHeading("Matching Tags (${uiState.tagResults.size})")
            }
            items(uiState.tagResults, key = { "tag_${it.tagId}" }) { tag ->
                TagResultCard(tag = tag, onClick = { onTagClick(tag) })
            }
        }

        if (isEmpty) {
            item(key = "empty_state") {
                DiscoveryEmptyState(
                    hasActiveQuery = uiState.query.isNotBlank() || uiState.selectedTags.isNotEmpty()
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun DiscoveryEmptyState(hasActiveQuery: Boolean) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = AppSpacing.Large),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.SearchOff,
                contentDescription = null,
                modifier = Modifier.size(AppSizes.IconExtraLarge),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(AppSpacing.ListItemVerticalPadding))
            Text(
                text = if (hasActiveQuery) "No matches found" else "Universal Discovery Hub",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(AppSpacing.ExtraSmall))
            Text(
                text = if (hasActiveQuery) {
                    "Try broadening your search terms or clearing active tag filters."
                } else {
                    "Type a title, author, or select tag filters above to search across your library and web fiction."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LibraryResultCard(item: EngineSearchResult, onClick: () -> Unit) {
    val parsedType = item.mediaType.toMediaTypeOrUnknown()
    val subtitleText = listOfNotNull(
        item.metadata.creator?.takeIf { it.isNotBlank() }
            ?: item.subtitle.takeIf { it.isNotBlank() }
            ?: item.metadata.summary?.takeIf { it.isNotBlank() },
        item.metadata.year?.toString()
    ).joinToString(" • ")

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(AppCornerRadius.Small)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.ListItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LibraryResultThumbnail(thumbnailUrl = item.thumbnailUrl, mediaType = parsedType, title = item.title)

            Spacer(modifier = Modifier.width(AppSpacing.ListItemVerticalPadding))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitleText.isNotBlank()) {
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(AppSpacing.ExtraSmall))
                Surface(
                    shape = RoundedCornerShape(AppCornerRadius.ExtraSmall),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = parsedType.getDisplayName(),
                        modifier = Modifier.padding(horizontal = AppSpacing.Small, vertical = AppSpacing.ExtraSmall),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryResultThumbnail(
    thumbnailUrl: String?,
    mediaType: MediaType,
    title: String
) {
    Box(
        modifier = Modifier
            .width(AppSizes.ThumbnailSmall)
            .height(AppSizes.ThumbnailMedium)
            .clip(RoundedCornerShape(AppCornerRadius.Small))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        if (!thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = mediaTypeIcon(mediaType),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

private fun mediaTypeIcon(mediaType: MediaType): ImageVector = when (mediaType) {
    MediaType.BOOK, MediaType.EBOOK -> Icons.Default.MenuBook
    MediaType.AUDIOBOOK -> Icons.Default.Headphones
    MediaType.MUSIC, MediaType.MUSIC_TRACK, MediaType.MUSIC_ALBUM, MediaType.AUDIO -> Icons.Default.MusicNote
    MediaType.COMIC, MediaType.MANGA -> Icons.Default.AutoStories
    MediaType.MOVIE, MediaType.DOCUMENTARY, MediaType.VIDEO -> Icons.Default.Movie
    MediaType.TV_SHOW -> Icons.Default.Tv
    MediaType.PODCAST, MediaType.PODCAST_EPISODE, MediaType.PODCAST_SERIES -> Icons.Default.Podcasts
    MediaType.DOCUMENT, MediaType.MAGAZINE, MediaType.NEWSPAPER, MediaType.JOURNAL -> Icons.Default.Description
    else -> Icons.Default.Folder
}

@Composable
private fun WebFictionStoryCard(story: DownloadedStory, onClick: () -> Unit) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(AppCornerRadius.Small)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.ListItemVerticalPadding)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = story.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(AppCornerRadius.ExtraSmall),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "${story.totalChapters} ch",
                        modifier = Modifier.padding(horizontal = AppSpacing.Small, vertical = AppSpacing.ExtraSmall),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Text(
                text = "By ${story.author} • ${story.site}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!story.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(AppSpacing.ExtraSmall))
                Text(
                    text = story.description.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TagResultCard(tag: UnifiedTag, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(AppCornerRadius.Small)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.ListItemVerticalPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    Icons.Default.Tag,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(AppSizes.IconMedium)
                )
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Column {
                    Text(
                        text = tag.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (!tag.description.isNullOrBlank()) {
                        Text(
                            text = tag.description.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Text(
                text = "${tag.usageCount} items",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
