@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.collections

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.data.MediaType
import com.universalmedialibrary.data.getDisplayName
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.SmartCollectionRule
import com.universalmedialibrary.data.toMediaTypeOrUnknown
import com.universalmedialibrary.ui.components.AppCornerRadius
import com.universalmedialibrary.ui.components.AppSizes
import com.universalmedialibrary.ui.components.AppSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartCollectionDetailScreen(
    onItemClick: (MediaItem) -> Unit,
    onBackClick: () -> Unit,
    viewModel: SmartCollectionDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            SmartCollectionDetailTopBar(
                title = uiState.rule?.name ?: "Smart Collection",
                itemCount = uiState.items.size,
                isRefreshing = uiState.isRefreshing,
                onBackClick = onBackClick,
                onRefreshClick = viewModel::refresh
            )
        }
    ) { paddingValues ->
        SmartCollectionDetailContent(
            uiState = uiState,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            onItemClick = onItemClick,
            onRefreshClick = viewModel::refresh
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartCollectionDetailTopBar(
    title: String,
    itemCount: Int,
    isRefreshing: Boolean,
    onBackClick: () -> Unit,
    onRefreshClick: () -> Unit
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "$itemCount items",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        },
        actions = {
            IconButton(onClick = onRefreshClick, enabled = !isRefreshing) {
                if (isRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(AppSizes.IconMedium))
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh collection")
                }
            }
        }
    )
}

@Composable
private fun SmartCollectionDetailContent(
    uiState: SmartCollectionDetailUiState,
    modifier: Modifier = Modifier,
    onItemClick: (MediaItem) -> Unit,
    onRefreshClick: () -> Unit
) {
    if (uiState.isLoading) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(AppSpacing.Medium),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
    ) {
        uiState.rule?.let { rule ->
            item(key = "rule_metadata") {
                RuleMetadataCard(
                    rule = rule,
                    ruleSummary = uiState.ruleSummary,
                    targetMediaTypes = uiState.targetMediaTypes
                )
            }
        }

        if (uiState.error != null) {
            item(key = "error_banner") {
                Text(
                    text = uiState.error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        if (uiState.items.isEmpty()) {
            item(key = "empty_items") {
                EmptySmartCollectionState(
                    isRefreshing = uiState.isRefreshing,
                    onRefreshClick = onRefreshClick
                )
            }
        } else {
            item(key = "items_header") {
                Text(
                    text = "Matching Items (${uiState.items.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(uiState.items, key = { it.itemId }) { item ->
                SmartCollectionItemCard(item = item, onClick = { onItemClick(item) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleMetadataCard(
    rule: SmartCollectionRule,
    ruleSummary: String,
    targetMediaTypes: List<String>
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Medium),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.Small)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Text(
                    text = rule.collectionType.name.replace('_', ' '),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (!rule.description.isNullOrBlank()) {
                Text(
                    text = rule.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (ruleSummary.isNotBlank()) {
                Text(
                    text = "Rules: $ruleSummary",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            val sortDir = if (rule.sortDescending) "descending" else "ascending"
            Text(
                text = "Sorted by ${rule.sortBy} ($sortDir)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (targetMediaTypes.isNotEmpty()) {
                TargetMediaTypesRow(targetMediaTypes = targetMediaTypes)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetMediaTypesRow(targetMediaTypes: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.ExtraSmall)
    ) {
        targetMediaTypes.forEach { rawType ->
            Surface(
                shape = RoundedCornerShape(AppCornerRadius.ExtraSmall),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Text(
                    text = rawType.toMediaTypeOrUnknown().getDisplayName(),
                    modifier = Modifier.padding(
                        horizontal = AppSpacing.Small,
                        vertical = AppSpacing.ExtraSmall
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@Composable
private fun EmptySmartCollectionState(
    isRefreshing: Boolean,
    onRefreshClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppSpacing.Small)
        ) {
            Text(
                text = "No matching items cached yet",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Refresh this smart collection to re-evaluate its rules against your library.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onRefreshClick, enabled = !isRefreshing) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(AppSizes.IconSmall)
                )
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Text("Refresh Now")
            }
        }
    }
}

@Composable
private fun SmartCollectionItemCard(
    item: MediaItem,
    onClick: () -> Unit
) {
    val parsedType = item.mediaType.toMediaTypeOrUnknown()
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
            Box(
                modifier = Modifier
                    .size(AppSizes.IconExtraLarge)
                    .clip(RoundedCornerShape(AppCornerRadius.Small))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = itemIconForMediaType(parsedType),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(modifier = Modifier.width(AppSpacing.ListItemVerticalPadding))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(AppSpacing.ExtraSmall))
                Surface(
                    shape = RoundedCornerShape(AppCornerRadius.ExtraSmall),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = parsedType.getDisplayName(),
                        modifier = Modifier.padding(
                            horizontal = AppSpacing.Small,
                            vertical = AppSpacing.ExtraSmall
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun itemIconForMediaType(mediaType: MediaType): ImageVector = when (mediaType) {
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
