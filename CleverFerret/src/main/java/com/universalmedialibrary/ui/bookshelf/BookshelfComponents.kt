package com.universalmedialibrary.ui.bookshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1
import com.cleverferret.core.designsystem.theme.LocalSemanticTheme
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.ktheme.compose.AccessibleRatingGroup
import com.universalmedialibrary.data.local.entity.BookDetails
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.ui.media.theme.MediaColors
import com.universalmedialibrary.ui.modern.theme.LocalCFTokens
import kotlin.math.absoluteValue

private const val PERCENT_MULTIPLIER = 100f
private const val OVERLAY_SCRIM_ALPHA = 0.6f

@Suppress("FunctionNaming")
@Composable
fun EnhancedBookCard(
    book: BookDetails,
    onClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    progress: MediaProgress? = null,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() },
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column {
            BookCoverWithOverlays(
                book = book,
                onFavoriteToggle = onFavoriteToggle
            )
            BookCardMetadata(
                book = book,
                progress = progress
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun BookCoverWithOverlays(
    book: BookDetails,
    onFavoriteToggle: () -> Unit
) {
    Box {
        EnhancedPlaceholderCover(
            title = book.metadata.title,
            author = book.authorName
        )

        val colorScheme = MaterialTheme.colorScheme
        val semanticTheme = LocalSemanticTheme.current
        val downloadedColor = remember(colorScheme, semanticTheme) {
            resolveSuccessAccentColor(colorScheme, semanticTheme)
        }

        // Favorite button overlay
        IconButton(
            onClick = onFavoriteToggle,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            Icon(
                imageVector = if (book.metadata.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Toggle Favorite",
                tint = if (book.metadata.isFavorite) colorScheme.error else colorScheme.inverseOnSurface,
                modifier = Modifier
                    .background(
                        colorScheme.inverseSurface.copy(alpha = OVERLAY_SCRIM_ALPHA),
                        RoundedCornerShape(50)
                    )
                    .padding(4.dp)
            )
        }

        // Download status indicator
        if (book.metadata.isDownloaded) {
            Icon(
                Icons.Default.CloudDone,
                contentDescription = "Downloaded",
                tint = downloadedColor,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(
                        colorScheme.surface.copy(alpha = OVERLAY_SCRIM_ALPHA),
                        RoundedCornerShape(50)
                    )
                    .padding(4.dp)
                    .size(16.dp)
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun BookCardMetadata(
    book: BookDetails,
    progress: MediaProgress?
) {
    Column(modifier = Modifier.padding(12.dp)) {
        Text(
            text = book.metadata.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (book.authorName != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = book.authorName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (book.metadata.rating != null) {
            Spacer(modifier = Modifier.height(6.dp))
            RatingStars(
                rating = book.metadata.rating,
                modifier = Modifier.fillMaxWidth()
            )
        }

        val normalizedProgress = progress?.normalizedPercentage() ?: 0f
        if (normalizedProgress > 0f) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { normalizedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${(normalizedProgress * PERCENT_MULTIPLIER).toInt()}% complete",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun CompactBookCard(
    book: BookDetails,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .width(120.dp)
            .clickable { onClick() },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column {
            EnhancedPlaceholderCover(
                title = book.metadata.title,
                author = book.authorName,
                modifier = Modifier.height(160.dp)
            )

            Column(modifier = Modifier.padding(8.dp)) {
                Text(
                    text = book.metadata.title,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (book.authorName != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = book.authorName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
fun ListBookItem(
    book: BookDetails,
    onClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    progress: MediaProgress? = null,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EnhancedPlaceholderCover(
                title = book.metadata.title,
                author = book.authorName,
                modifier = Modifier
                    .width(60.dp)
                    .height(80.dp)
                    .clip(RoundedCornerShape(6.dp))
            )

            Spacer(modifier = Modifier.width(12.dp))

            ListBookInfo(
                book = book,
                progress = progress,
                modifier = Modifier.weight(1f)
            )

            ListBookActions(
                isFavorite = book.metadata.isFavorite,
                isDownloaded = book.metadata.isDownloaded,
                onFavoriteToggle = onFavoriteToggle
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ListBookInfo(
    book: BookDetails,
    progress: MediaProgress?,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = book.metadata.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (book.authorName != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = book.authorName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (book.metadata.rating != null) {
            Spacer(modifier = Modifier.height(4.dp))
            RatingStars(rating = book.metadata.rating)
        }

        val normalizedProgress = progress?.normalizedPercentage() ?: 0f
        if (normalizedProgress > 0f) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(
                    progress = { normalizedProgress },
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${(normalizedProgress * PERCENT_MULTIPLIER).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ListBookActions(
    isFavorite: Boolean,
    isDownloaded: Boolean,
    onFavoriteToggle: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val semanticTheme = LocalSemanticTheme.current
    val downloadedColor = remember(colorScheme, semanticTheme) {
        resolveSuccessAccentColor(colorScheme, semanticTheme)
    }
    Column {
        IconButton(onClick = onFavoriteToggle) {
            Icon(
                imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Toggle Favorite",
                tint = if (isFavorite) colorScheme.error else colorScheme.onSurfaceVariant
            )
        }

        if (isDownloaded) {
            Icon(
                Icons.Default.CloudDone,
                contentDescription = "Downloaded",
                tint = downloadedColor,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun CoverFlowCard(
    book: BookDetails,
    onClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .width(200.dp)
            .clickable { onClick() },
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column {
            Box {
                EnhancedPlaceholderCover(
                    title = book.metadata.title,
                    author = book.authorName,
                    modifier = Modifier.height(280.dp)
                )

                // Favorite overlay
                val colorScheme = MaterialTheme.colorScheme
                IconButton(
                    onClick = onFavoriteToggle,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                ) {
                    Icon(
                        imageVector = if (book.metadata.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Toggle Favorite",
                        tint = if (book.metadata.isFavorite) colorScheme.error else colorScheme.inverseOnSurface,
                        modifier = Modifier
                            .background(
                                colorScheme.inverseSurface.copy(alpha = OVERLAY_SCRIM_ALPHA),
                                RoundedCornerShape(50)
                            )
                            .padding(6.dp)
                    )
                }
            }

            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = book.metadata.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                if (book.authorName != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = book.authorName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (book.metadata.rating != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    RatingStars(
                        rating = book.metadata.rating,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

private const val LUMINANCE_CONTRAST_THRESHOLD = 0.2f

@Composable
private fun resolvePlaceholderColors(): List<Color> {
    val tokens = runCatching { LocalCFTokens.current }.getOrNull()
    return if (tokens != null && tokens.placeholderCoverColors.isNotEmpty()) {
        tokens.placeholderCoverColors
    } else {
        listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.inversePrimary
        )
    }
}

@Composable
fun EnhancedPlaceholderCover(
    title: String,
    author: String?,
    modifier: Modifier = Modifier
) {
    val colors = resolvePlaceholderColors()
    val color = colors[title.hashCode().absoluteValue % colors.size]
    val colorScheme = MaterialTheme.colorScheme
    val contentColor = remember(color, colorScheme) {
        WcagContrastCorrector.resolveAccessibleContentColor(
            container = color,
            preferred = if (color.luminance() < LUMINANCE_CONTRAST_THRESHOLD) {
                colorScheme.onPrimary
            } else {
                colorScheme.onSurface
            },
            fallbacks = listOf(colorScheme.onSurface, colorScheme.surface),
            minContrast = WcagContrastCorrector.MIN_NON_TEXT_CONTRAST,
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 220.dp)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Book,
                contentDescription = "Media image",
                modifier = Modifier.size(40.dp),
                tint = contentColor.copy(alpha = 0.8f)
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                color = contentColor,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium
            )

            if (author != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = contentColor.copy(alpha = 0.9f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun resolveSuccessAccentColor(
    colorScheme: ColorScheme,
    semanticTheme: KthemeThemeAdapterV1.SemanticTheme?,
): Color {
    val candidate = semanticTheme?.let {
        WcagContrastCorrector.parseHexColor(it.color(KthemeThemeAdapterV1.SemanticRole.STATE_SUCCESS))
    } ?: MediaColors.MediaColorPalette.fromColorScheme(colorScheme).success
    return WcagContrastCorrector.adjustLightnessForContrast(
        foreground = candidate,
        referenceSurfaces = listOf(colorScheme.surface, colorScheme.background),
        minContrast = WcagContrastCorrector.MIN_NON_TEXT_CONTRAST,
    )
}

@Composable
fun RatingStars(
    rating: Float,
    modifier: Modifier = Modifier,
    maxStars: Int = 5
) {
    val colorScheme = MaterialTheme.colorScheme
    val semanticTheme = LocalSemanticTheme.current
    val filledTint = remember(colorScheme, semanticTheme) {
        resolveRatingStarColor(colorScheme, semanticTheme)
    }
    AccessibleRatingGroup(
        rating = rating,
        maxStars = maxStars,
        modifier = modifier
    ) { _, isFilled ->
        Icon(
            imageVector = if (isFilled) Icons.Default.Star else Icons.Default.StarBorder,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = if (isFilled) filledTint else colorScheme.outline
        )
    }
}
