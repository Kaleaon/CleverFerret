package com.universalmedialibrary.ui.metadata.review

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import coil.compose.AsyncImage
import com.universalmedialibrary.ui.media.theme.MediaElevation
import com.universalmedialibrary.ui.media.theme.MediaSizes
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedFieldAlternative
import com.universalmedialibrary.data.local.entity.StagedFieldProvenance
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.local.entity.StagedProvenanceMapper
import com.universalmedialibrary.services.metadata.aggregation.MetadataField

private const val HIGH_CONFIDENCE_THRESHOLD = 0.80f
private const val MEDIUM_CONFIDENCE_THRESHOLD = 0.50f
private const val PERCENT_SCALE = 100
private const val HIGH_BADGE_HEX = 0xFF2E7D32
private const val MEDIUM_BADGE_HEX = 0xFFED6C02
private const val LOW_BADGE_HEX = 0xFFD32F2F

private enum class BatchConfirmationAction {
    APPROVE_ALL,
    DISCARD_ALL
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("LongParameterList", "LongMethod")
fun MetadataReviewQueueScreen(
    state: MetadataReviewQueueUiState,
    onBackClick: () -> Unit,
    onFilterChange: (ConfidenceFilter) -> Unit,
    onMediaKindFilterChange: (MediaKindFilter) -> Unit = {},
    onApproveCandidate: (Long) -> Unit,
    onApproveAll: () -> Unit,
    onDiscardCandidate: (Long) -> Unit,
    onDiscardAll: () -> Unit,
    onSelectCandidateForEdit: (StagedMetadataCandidate?) -> Unit,
    onSaveAndApproveEdited: (StagedMetadataCandidate) -> Unit,
    onSelectAlternative: (Long, MetadataField, StagedFieldAlternative) -> Unit = { _, _, _ -> },
    onToggleFieldLock: (Long, MetadataField) -> Unit = { _, _ -> },
    onSaveAndApproveEditedWithLock: ((StagedMetadataCandidate, Boolean) -> Unit)? = null
) {
    var pendingBatchAction by remember { mutableStateOf<BatchConfirmationAction?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Metadata Review Queue") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.candidateDiffs.isNotEmpty()) {
                        IconButton(onClick = { pendingBatchAction = BatchConfirmationAction.APPROVE_ALL }) {
                            Icon(Icons.Default.DoneAll, contentDescription = "Approve All")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            MediaKindFilterRow(
                selectedKind = state.mediaKindFilter,
                kindCounts = state.kindCounts,
                onSelectKind = onMediaKindFilterChange
            )
            ConfidenceFilterRow(
                selectedFilter = state.filter,
                onSelectFilter = onFilterChange
            )

            if (state.candidateDiffs.isNotEmpty()) {
                BatchActionsHeader(
                    visibleCount = state.candidateDiffs.size,
                    onRequestApproveAll = { pendingBatchAction = BatchConfirmationAction.APPROVE_ALL },
                    onRequestDiscardAll = { pendingBatchAction = BatchConfirmationAction.DISCARD_ALL }
                )
            }

            ReviewQueueContent(
                state = state,
                onApproveCandidate = onApproveCandidate,
                onDiscardCandidate = onDiscardCandidate,
                onSelectCandidateForEdit = onSelectCandidateForEdit,
                onSelectAlternative = onSelectAlternative,
                onToggleFieldLock = onToggleFieldLock
            )
        }
    }

    pendingBatchAction?.let { action ->
        BatchActionConfirmationDialog(
            action = action,
            visibleItems = state.candidateDiffs,
            onDismiss = { pendingBatchAction = null },
            onConfirm = {
                when (action) {
                    BatchConfirmationAction.APPROVE_ALL -> onApproveAll()
                    BatchConfirmationAction.DISCARD_ALL -> onDiscardAll()
                }
                pendingBatchAction = null
            }
        )
    }

    state.selectedCandidateForEdit?.let { candidate ->
        EditCandidateDialog(
            candidate = candidate,
            onDismiss = { onSelectCandidateForEdit(null) },
            onSaveAndApprove = { edited, lockEditedFields ->
                if (onSaveAndApproveEditedWithLock != null) {
                    onSaveAndApproveEditedWithLock(edited, lockEditedFields)
                } else {
                    onSaveAndApproveEdited(edited)
                }
            }
        )
    }
}

@Composable
private fun MediaKindFilterRow(
    selectedKind: MediaKindFilter,
    kindCounts: Map<MediaKindFilter, Int>,
    onSelectKind: (MediaKindFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MediaSpacing.LG, vertical = MediaSpacing.XS),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        MediaKindFilter.entries.forEach { kind ->
            val count = kindCounts[kind] ?: 0
            if (kind == MediaKindFilter.ALL || kind == selectedKind || count > 0) {
                val label = if (count > 0) "${kind.label} ($count)" else kind.label
                FilterChip(
                    selected = selectedKind == kind,
                    onClick = { onSelectKind(kind) },
                    label = { Text(label) }
                )
            }
        }
    }
}

@Composable
private fun ConfidenceFilterRow(
    selectedFilter: ConfidenceFilter,
    onSelectFilter: (ConfidenceFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MediaSpacing.LG, vertical = MediaSpacing.XS),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        ConfidenceFilter.entries.forEach { filter ->
            FilterChip(
                selected = selectedFilter == filter,
                onClick = { onSelectFilter(filter) },
                label = {
                    Text(
                        when (filter) {
                            ConfidenceFilter.ALL -> "All"
                            ConfidenceFilter.HIGH -> "High (≥80%)"
                            ConfidenceFilter.MEDIUM -> "Med (50-79%)"
                            ConfidenceFilter.LOW -> "Low (<50%)"
                        }
                    )
                }
            )
        }
    }
}

@Composable
private fun BatchActionsHeader(
    visibleCount: Int,
    onRequestApproveAll: () -> Unit,
    onRequestDiscardAll: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MediaSpacing.LG, vertical = MediaSpacing.XS),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.MD),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$visibleCount Pending Candidate(s)",
                style = MaterialTheme.typography.titleMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)) {
                Button(
                    onClick = onRequestApproveAll,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(modifier = Modifier.width(MediaSpacing.XS))
                    Text("Approve All")
                }
                OutlinedButton(
                    onClick = onRequestDiscardAll,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Close, contentDescription = null)
                    Spacer(modifier = Modifier.width(MediaSpacing.XS))
                    Text("Discard All")
                }
            }
        }
    }
}

@Composable
private fun BatchActionConfirmationDialog(
    action: BatchConfirmationAction,
    visibleItems: List<CandidateDiffItem>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val affectedKinds = visibleItems
        .groupingBy { it.mediaKind.label }
        .eachCount()
        .entries
        .joinToString(", ") { "${it.value} ${it.key}" }
    val isApprove = action == BatchConfirmationAction.APPROVE_ALL

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (isApprove) "Approve ${visibleItems.size} Candidate(s)?" else "Discard ${visibleItems.size} Candidate(s)?")
        },
        text = {
            val summary = if (isApprove) {
                "This will commit staged metadata for ${visibleItems.size} visible candidate(s) ($affectedKinds) into your library."
            } else {
                "This will permanently delete ${visibleItems.size} staged candidate(s) ($affectedKinds) without modifying your library."
            }
            Text(summary)
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (isApprove) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                } else {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                }
            ) {
                Text(if (isApprove) "Confirm Approve All" else "Confirm Discard All")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ReviewQueueContent(
    state: MetadataReviewQueueUiState,
    onApproveCandidate: (Long) -> Unit,
    onDiscardCandidate: (Long) -> Unit,
    onSelectCandidateForEdit: (StagedMetadataCandidate?) -> Unit,
    onSelectAlternative: (Long, MetadataField, StagedFieldAlternative) -> Unit,
    onToggleFieldLock: (Long, MetadataField) -> Unit
) {
    when {
        state.isLoading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        state.candidateDiffs.isEmpty() -> {
            EmptyReviewQueueState()
        }
        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(MediaSpacing.LG),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.LG)
            ) {
                items(
                    items = state.candidateDiffs,
                    key = { it.candidate.candidateId }
                ) { diffItem ->
                    CandidateDiffCard(
                        item = diffItem,
                        onApprove = { onApproveCandidate(diffItem.candidate.candidateId) },
                        onDiscard = { onDiscardCandidate(diffItem.candidate.candidateId) },
                        onEdit = { onSelectCandidateForEdit(diffItem.candidate) },
                        onSelectAlternative = { field, alt ->
                            onSelectAlternative(diffItem.candidate.candidateId, field, alt)
                        },
                        onToggleFieldLock = { field ->
                            onToggleFieldLock(diffItem.candidate.candidateId, field)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyReviewQueueState() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(MediaSpacing.XXL),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(MediaSizes.IconHuge),
                tint = MaterialTheme.colorScheme.outline
            )
            Spacer(modifier = Modifier.height(MediaSpacing.LG))
            Text(
                text = "No pending metadata candidates",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(MediaSpacing.SM))
            Text(
                text = "Automated enrichments and AI suggestions will appear here for review.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
fun CandidateDiffCard(
    item: CandidateDiffItem,
    onApprove: () -> Unit,
    onDiscard: () -> Unit,
    onEdit: () -> Unit,
    onSelectAlternative: (MetadataField, StagedFieldAlternative) -> Unit = { _, _ -> },
    onToggleFieldLock: (MetadataField) -> Unit = {}
) {
    val confidencePct = (item.candidate.confidenceScore * PERCENT_SCALE).toInt()
    val badgeColor = when {
        item.candidate.confidenceScore >= HIGH_CONFIDENCE_THRESHOLD -> Color(HIGH_BADGE_HEX)
        item.candidate.confidenceScore >= MEDIUM_CONFIDENCE_THRESHOLD -> Color(MEDIUM_BADGE_HEX)
        else -> Color(LOW_BADGE_HEX)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = MediaElevation.SM)
    ) {
        Column(modifier = Modifier.padding(MediaSpacing.LG)) {
            CandidateCardHeader(item = item, confidencePct = confidencePct, badgeColor = badgeColor)

            Spacer(modifier = Modifier.height(MediaSpacing.MD))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(MediaSpacing.MD))

            val groupedDiffs = item.fieldDiffs.groupBy { it.section }
            groupedDiffs.forEach { (section, sectionDiffs) ->
                Text(
                    text = section.label.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(MediaSpacing.SM))
                sectionDiffs.forEach { diff ->
                    FieldDiffRow(
                        diff = diff,
                        onSelectAlternative = onSelectAlternative,
                        onToggleFieldLock = onToggleFieldLock
                    )
                    Spacer(modifier = Modifier.height(MediaSpacing.SM))
                }
                Spacer(modifier = Modifier.height(MediaSpacing.XS))
            }

            Spacer(modifier = Modifier.height(MediaSpacing.XS))
            CandidateCardActions(onEdit = onEdit, onDiscard = onDiscard, onApprove = onApprove)
        }
    }
}

@Composable
private fun CandidateCardHeader(
    item: CandidateDiffItem,
    confidencePct: Int,
    badgeColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val coverUrl = item.candidate.coverImagePath ?: item.currentMetadata?.coverImagePath
        if (!coverUrl.isNullOrBlank()) {
            AsyncImage(
                model = coverUrl,
                contentDescription = "Cover preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = MediaSizes.ThumbnailSmall, height = MediaSizes.ThumbnailMedium)
                    .clip(MaterialTheme.shapes.small)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.mediaItemName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Source: ${item.candidate.source}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(MediaSpacing.XS))
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.extraSmall
            ) {
                Text(
                    text = item.mediaKind.label,
                    modifier = Modifier.padding(horizontal = MediaSpacing.SM, vertical = MediaSpacing.XXS),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
        Surface(
            color = badgeColor,
            shape = MaterialTheme.shapes.small
        ) {
            Text(
                text = "$confidencePct% Match",
                modifier = Modifier.padding(horizontal = MediaSpacing.SM, vertical = MediaSpacing.XS),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White
            )
        }
    }
}

@Composable
private fun CandidateCardActions(
    onEdit: () -> Unit,
    onDiscard: () -> Unit,
    onApprove: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onEdit) {
            Icon(Icons.Default.Edit, contentDescription = "Edit Candidate")
        }
        OutlinedButton(
            onClick = onDiscard,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) {
            Text("Discard")
        }
        Spacer(modifier = Modifier.width(MediaSpacing.SM))
        Button(onClick = onApprove) {
            Text("Approve")
        }
    }
}

@Composable
fun FieldDiffRow(
    diff: FieldDiff,
    onSelectAlternative: (MetadataField, StagedFieldAlternative) -> Unit = { _, _ -> },
    onToggleFieldLock: (MetadataField) -> Unit = {}
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = if (diff.isDifferent) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.surface
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.MD),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(MediaSpacing.XXS)
                ) {
                    FieldDiffHeader(fieldName = diff.fieldName, provenance = diff.provenance)
                    if (diff.currentValue != null) {
                        Text(
                            text = "Current: ${diff.currentValue}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Proposed: ${diff.proposedValue ?: "<empty>"}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (diff.isDifferent) FontWeight.Medium else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                val metadataField = diff.metadataField
                if (metadataField != null) {
                    IconButton(onClick = { onToggleFieldLock(metadataField) }) {
                        Icon(
                            imageVector = if (diff.isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = if (diff.isLocked) {
                                "Unlock ${diff.fieldName}"
                            } else {
                                "Lock ${diff.fieldName}"
                            },
                            tint = if (diff.isLocked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        )
                    }
                }
            }

            val metadataField = diff.metadataField
            if (metadataField != null && diff.alternatives.size > 1) {
                FieldAlternativeChipsRow(
                    diff = diff,
                    metadataField = metadataField,
                    onSelectAlternative = onSelectAlternative
                )
            }
        }
    }
}

@Composable
private fun FieldDiffHeader(
    fieldName: String,
    provenance: StagedFieldProvenance?
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        Text(
            text = fieldName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (provenance != null) {
            val providerLabel = StagedProvenanceMapper.formatSourceLabel(provenance.source)
            val confidencePct = (provenance.confidence * PERCENT_SCALE).toInt()
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.extraSmall,
                tonalElevation = MediaElevation.XS
            ) {
                Text(
                    text = "$providerLabel · $confidencePct%",
                    modifier = Modifier.padding(horizontal = MediaSpacing.SM, vertical = MediaSpacing.XXS),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FieldAlternativeChipsRow(
    diff: FieldDiff,
    metadataField: MetadataField,
    onSelectAlternative: (MetadataField, StagedFieldAlternative) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        diff.alternatives.forEach { alt ->
            val isSelected = diff.provenance?.source == alt.source && diff.proposedValue == alt.value
            val providerLabel = StagedProvenanceMapper.formatSourceLabel(alt.source)
            val pct = (alt.confidence * PERCENT_SCALE).toInt()
            val label = if (isSelected) {
                "$providerLabel (Selected)"
            } else {
                "$providerLabel · $pct%"
            }
            FilterChip(
                selected = isSelected,
                onClick = { onSelectAlternative(metadataField, alt) },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            )
        }
    }
}

private class CandidateEditFormState(
    candidate: StagedMetadataCandidate,
    val initialPayload: StagedMediaPayload?
) {
    var title by mutableStateOf(candidate.title.orEmpty())
    var sortTitle by mutableStateOf(candidate.sortTitle.orEmpty())
    var originalTitle by mutableStateOf(candidate.originalTitle.orEmpty())
    var year by mutableStateOf(candidate.year?.toString().orEmpty())
    var rating by mutableStateOf(candidate.rating?.toString().orEmpty())
    var summary by mutableStateOf(candidate.summary.orEmpty())
    var plot by mutableStateOf(candidate.plot.orEmpty())
    var tagline by mutableStateOf(candidate.tagline.orEmpty())
    var coverImagePath by mutableStateOf(candidate.coverImagePath.orEmpty())
    var backdropImagePath by mutableStateOf(candidate.backdropImagePath.orEmpty())
    var language by mutableStateOf(candidate.language.orEmpty())
    var country by mutableStateOf(candidate.country.orEmpty())
    var tags by mutableStateOf(candidate.tags.orEmpty())

    // Book fields
    var subtitle by mutableStateOf(initialPayload?.book?.subtitle.orEmpty())
    var authors by mutableStateOf(initialPayload?.book?.authors?.joinToString(", ").orEmpty())
    var publisher by mutableStateOf(initialPayload?.book?.publisher.orEmpty())
    var isbn by mutableStateOf(initialPayload?.book?.isbn.orEmpty())
    var isbn13 by mutableStateOf(initialPayload?.book?.isbn13.orEmpty())
    var pageCount by mutableStateOf(initialPayload?.book?.pageCount?.toString().orEmpty())
    var series by mutableStateOf(initialPayload?.book?.series.orEmpty())
    var seriesIndex by mutableStateOf(initialPayload?.book?.seriesIndex?.toString().orEmpty())
    var bookGenres by mutableStateOf(initialPayload?.book?.genres?.joinToString(", ").orEmpty())

    // Movie fields
    var director by mutableStateOf(initialPayload?.movie?.director.orEmpty())
    var cast by mutableStateOf(initialPayload?.movie?.cast?.joinToString(", ").orEmpty())
    var runtime by mutableStateOf(initialPayload?.movie?.runtime?.toString().orEmpty())
    var imdbId by mutableStateOf(initialPayload?.movie?.imdbId.orEmpty())
    var tmdbId by mutableStateOf(initialPayload?.movie?.tmdbId.orEmpty())
    var certification by mutableStateOf(initialPayload?.movie?.certification.orEmpty())
    var movieGenres by mutableStateOf(initialPayload?.movie?.genres?.joinToString(", ").orEmpty())

    // Music fields
    var artist by mutableStateOf(initialPayload?.music?.artist.orEmpty())
    var albumArtist by mutableStateOf(initialPayload?.music?.albumArtist.orEmpty())
    var album by mutableStateOf(initialPayload?.music?.album.orEmpty())
    var composer by mutableStateOf(initialPayload?.music?.composer.orEmpty())
    var trackNumber by mutableStateOf(initialPayload?.music?.trackNumber?.toString().orEmpty())
    var discNumber by mutableStateOf(initialPayload?.music?.discNumber?.toString().orEmpty())
    var musicGenres by mutableStateOf(initialPayload?.music?.genres?.joinToString(", ").orEmpty())

    fun buildUpdatedCandidate(original: StagedMetadataCandidate): StagedMetadataCandidate {
        val kind = MediaKindFilter.fromMediaType(original.mediaType ?: initialPayload?.mediaType)
        val updatedPayload = buildUpdatedPayload(kind, original.mediaType ?: initialPayload?.mediaType)
        return original.copy(
            title = title.trim().ifBlank { null },
            sortTitle = sortTitle.trim().ifBlank { null },
            originalTitle = originalTitle.trim().ifBlank { null },
            year = year.trim().toIntOrNull(),
            rating = rating.trim().toFloatOrNull(),
            summary = summary.trim().ifBlank { null },
            plot = plot.trim().ifBlank { null },
            tagline = tagline.trim().ifBlank { null },
            coverImagePath = coverImagePath.trim().ifBlank { null },
            backdropImagePath = backdropImagePath.trim().ifBlank { null },
            language = language.trim().ifBlank { null },
            country = country.trim().ifBlank { null },
            tags = tags.trim().ifBlank { null },
            mediaPayloadJson = updatedPayload?.takeIf { it.hasContent() }?.toJson()
        )
    }

    private fun buildUpdatedPayload(kind: MediaKindFilter, rawMediaType: String?): StagedMediaPayload? {
        val bookPayload = if (kind == MediaKindFilter.BOOK || initialPayload?.book != null) {
            (initialPayload?.book ?: StagedBookPayload()).copy(
                subtitle = subtitle.trim().ifBlank { null },
                authors = splitCsv(authors),
                publisher = publisher.trim().ifBlank { null },
                isbn = isbn.trim().ifBlank { null },
                isbn13 = isbn13.trim().ifBlank { null },
                pageCount = pageCount.trim().toIntOrNull(),
                series = series.trim().ifBlank { null },
                seriesIndex = seriesIndex.trim().toFloatOrNull(),
                genres = splitCsv(bookGenres)
            ).takeIf { it.hasContent() }
        } else {
            initialPayload?.book
        }

        val moviePayload = if (kind == MediaKindFilter.MOVIE || initialPayload?.movie != null) {
            (initialPayload?.movie ?: StagedMoviePayload()).copy(
                director = director.trim().ifBlank { null },
                cast = splitCsv(cast),
                runtime = runtime.trim().toIntOrNull(),
                imdbId = imdbId.trim().ifBlank { null },
                tmdbId = tmdbId.trim().ifBlank { null },
                certification = certification.trim().ifBlank { null },
                genres = splitCsv(movieGenres)
            ).takeIf { it.hasContent() }
        } else {
            initialPayload?.movie
        }

        val musicPayload = if (kind == MediaKindFilter.MUSIC || initialPayload?.music != null) {
            (initialPayload?.music ?: StagedMusicPayload()).copy(
                artist = artist.trim().ifBlank { null },
                albumArtist = albumArtist.trim().ifBlank { null },
                album = album.trim().ifBlank { null },
                composer = composer.trim().ifBlank { null },
                trackNumber = trackNumber.trim().toIntOrNull(),
                discNumber = discNumber.trim().toIntOrNull(),
                genres = splitCsv(musicGenres)
            ).takeIf { it.hasContent() }
        } else {
            initialPayload?.music
        }

        return StagedMediaPayload(
            mediaType = rawMediaType,
            book = bookPayload,
            movie = moviePayload,
            music = musicPayload,
            extendedProperties = initialPayload?.extendedProperties.orEmpty(),
            fieldProvenance = initialPayload?.fieldProvenance.orEmpty(),
            fieldAlternatives = initialPayload?.fieldAlternatives.orEmpty()
        )
    }

    private fun splitCsv(raw: String): List<String> {
        return raw.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
}

@Composable
fun EditCandidateDialog(
    candidate: StagedMetadataCandidate,
    onDismiss: () -> Unit,
    onSaveAndApprove: (StagedMetadataCandidate, Boolean) -> Unit
) {
    val initialPayload = remember(candidate.candidateId, candidate.mediaPayloadJson) {
        StagedMediaPayload.fromJson(candidate.mediaPayloadJson)
    }
    val form = remember(candidate.candidateId) {
        CandidateEditFormState(candidate, initialPayload)
    }
    val mediaKind = remember(candidate.mediaType, initialPayload?.mediaType) {
        MediaKindFilter.fromMediaType(candidate.mediaType ?: initialPayload?.mediaType)
    }
    var lockEditedFields by remember(candidate.candidateId) { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit ${mediaKind.label} Candidate") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MediaSizes.HeroHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = lockEditedFields,
                            role = Role.Checkbox,
                            onValueChange = { lockEditedFields = it }
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = lockEditedFields,
                        onCheckedChange = null
                    )
                    Spacer(modifier = Modifier.width(MediaSpacing.SM))
                    Text(
                        text = "Lock edited fields against future scans",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                CommonEditFields(form = form)
                when {
                    mediaKind == MediaKindFilter.BOOK || initialPayload?.book != null -> {
                        BookEditFields(form = form)
                    }
                    mediaKind == MediaKindFilter.MOVIE || initialPayload?.movie != null -> {
                        MovieEditFields(form = form)
                    }
                    mediaKind == MediaKindFilter.MUSIC || initialPayload?.music != null -> {
                        MusicEditFields(form = form)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSaveAndApprove(form.buildUpdatedCandidate(candidate), lockEditedFields) }) {
                Text("Save & Approve")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun CommonEditFields(form: CandidateEditFormState) {
    Text("Common Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    EditField("Title", form.title) { form.title = it }
    EditField("Sort Title", form.sortTitle) { form.sortTitle = it }
    EditField("Original Title", form.originalTitle) { form.originalTitle = it }
    EditField("Year", form.year) { form.year = it }
    EditField("Rating", form.rating) { form.rating = it }
    EditField("Summary", form.summary, maxLines = 4) { form.summary = it }
    EditField("Plot", form.plot, maxLines = 4) { form.plot = it }
    EditField("Tagline", form.tagline) { form.tagline = it }
    EditField("Cover Image URL / Path", form.coverImagePath) { form.coverImagePath = it }
    EditField("Backdrop Image URL / Path", form.backdropImagePath) { form.backdropImagePath = it }
    EditField("Language", form.language) { form.language = it }
    EditField("Country", form.country) { form.country = it }
    EditField("Tags (comma separated)", form.tags) { form.tags = it }
}

@Composable
private fun BookEditFields(form: CandidateEditFormState) {
    HorizontalDivider(modifier = Modifier.padding(vertical = MediaSpacing.XS))
    Text("Book Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    EditField("Subtitle", form.subtitle) { form.subtitle = it }
    EditField("Authors (comma separated)", form.authors) { form.authors = it }
    EditField("Publisher", form.publisher) { form.publisher = it }
    EditField("ISBN", form.isbn) { form.isbn = it }
    EditField("ISBN-13", form.isbn13) { form.isbn13 = it }
    EditField("Page Count", form.pageCount) { form.pageCount = it }
    EditField("Series", form.series) { form.series = it }
    EditField("Series Index", form.seriesIndex) { form.seriesIndex = it }
    EditField("Genres (comma separated)", form.bookGenres) { form.bookGenres = it }
}

@Composable
private fun MovieEditFields(form: CandidateEditFormState) {
    HorizontalDivider(modifier = Modifier.padding(vertical = MediaSpacing.XS))
    Text("Movie Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    EditField("Director", form.director) { form.director = it }
    EditField("Cast (comma separated)", form.cast) { form.cast = it }
    EditField("Runtime (minutes)", form.runtime) { form.runtime = it }
    EditField("IMDb ID", form.imdbId) { form.imdbId = it }
    EditField("TMDB ID", form.tmdbId) { form.tmdbId = it }
    EditField("Certification", form.certification) { form.certification = it }
    EditField("Genres (comma separated)", form.movieGenres) { form.movieGenres = it }
}

@Composable
private fun MusicEditFields(form: CandidateEditFormState) {
    HorizontalDivider(modifier = Modifier.padding(vertical = MediaSpacing.XS))
    Text("Music Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    EditField("Artist", form.artist) { form.artist = it }
    EditField("Album Artist", form.albumArtist) { form.albumArtist = it }
    EditField("Album", form.album) { form.album = it }
    EditField("Composer", form.composer) { form.composer = it }
    EditField("Track #", form.trackNumber) { form.trackNumber = it }
    EditField("Disc #", form.discNumber) { form.discNumber = it }
    EditField("Genres (comma separated)", form.musicGenres) { form.musicGenres = it }
}

@Composable
private fun EditField(
    label: String,
    value: String,
    maxLines: Int = 2,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        maxLines = maxLines
    )
}
