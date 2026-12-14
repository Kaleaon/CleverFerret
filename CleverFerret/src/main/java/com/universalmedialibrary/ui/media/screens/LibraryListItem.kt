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
import com.cleverferret.core.designsystem.theme.LocalLiveRegionManager
import com.universalmedialibrary.ui.components.dynamicStateDescription
import com.universalmedialibrary.ui.media.components.*
import com.universalmedialibrary.ui.media.theme.*

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryListItem(
    item: MediaItem,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    isSelected: Boolean = false,
    selectionMode: Boolean = false
) {
    val liveRegionManager = LocalLiveRegionManager.current

    if (item.progress > 0) {
        LaunchedEffect(item.progress) {
            val percent = (item.progress * 100).toInt()
            liveRegionManager.announceProgress(percent, item.title)
        }
    }

    val rowBackground = if (isSelected) {
        MediaColors.AccentPrimary.copy(alpha = 0.14f)
    } else {
        Color.Transparent
    }
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    } else {
        Modifier.clickable(onClick = onClick)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .then(clickModifier)
            .padding(horizontal = MediaSpacing.ScreenHorizontal, vertical = MediaSpacing.SM),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Thumbnail
        Surface(
            modifier = Modifier
                .size(72.dp, 108.dp)
                .clip(RoundedCornerShape(MediaCorners.SM)),
            color = MediaColors.BackgroundSurface
        ) {
            if (item.imageUrl != null) {
                AsyncImage(
                    
                    model = item.imageUrl,
                    contentDescription = "Media image",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        imageVector = item.mediaType.icon,
                        contentDescription = "Media image",
                        tint = item.mediaType.color.copy(alpha = 0.5f),
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            
            // Progress overlay
            if (item.progress > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(MediaSpacing.XS),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val progressPercent = (item.progress * 100).toInt()
                    LinearProgressIndicator(
                        progress = { item.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(MediaCorners.Full))
                            .dynamicStateDescription("$progressPercent% completed"),
                        color = MediaColors.AccentPrimary,
                        trackColor = MediaColors.ProgressBackground
                    )
                }
            }
        }
        
        Spacer(modifier = Modifier.width(MediaSpacing.MD))
        
        // Info
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MediaTypography.BodyLarge,
                color = MediaColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium
            )
            
            item.subtitle?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MediaTypography.BodyMedium,
                    color = MediaColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            
            Spacer(modifier = Modifier.height(MediaSpacing.XS))
            
            // Metadata row
            Row(
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.MD),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item.rating?.let { rating ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = "Media image",
                            modifier = Modifier.size(14.dp),
                            tint = MediaColors.Warning
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = "%.1f".format(rating),
                            style = MediaTypography.LabelSmall,
                            color = MediaColors.TextTertiary
                        )
                    }
                }
                
                item.year?.let { year ->
                    Text(
                        text = year.toString(),
                        style = MediaTypography.LabelSmall,
                        color = MediaColors.TextTertiary
                    )
                }
                
                item.duration?.let { duration ->
                    Text(
                        text = duration,
                        style = MediaTypography.LabelSmall,
                        color = MediaColors.TextTertiary
                    )
                }
            }
        }
        
        // Action or selection indicator
        if (selectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) MediaColors.AccentPrimary else MediaColors.TextTertiary,
                modifier = Modifier.padding(horizontal = MediaSpacing.SM)
            )
        } else {
            IconButton(onClick = onClick) {
                Icon(
                    imageVector = if (item.progress > 0) Icons.Default.PlayArrow else Icons.Default.ChevronRight,
                    contentDescription = "Media image",
                    tint = if (item.progress > 0) MediaColors.AccentPrimary else MediaColors.TextTertiary
                )
            }
        }
    }
}
