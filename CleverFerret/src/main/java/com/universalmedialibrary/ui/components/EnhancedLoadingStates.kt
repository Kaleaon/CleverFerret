package com.universalmedialibrary.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Enhanced loading state with pulsing animation and descriptive text
 */
@Composable
fun EnhancedLoadingState(
    message: String = "Loading...",
    icon: ImageVector = Icons.Default.HourglassEmpty,
    modifier: Modifier = Modifier
) {
    val reduceMotion = com.universalmedialibrary.ui.theme.LocalReduceMotion.current
    val scale: Float
    val alpha: Float
    if (reduceMotion) {
        scale = 1f
        alpha = 1f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "loading")
        val animScale by infiniteTransition.animateFloat(
            initialValue = 0.8f,
            targetValue = 1.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "scale"
        )
        val animAlpha by infiniteTransition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "alpha"
        )
        scale = animScale
        alpha = animAlpha
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Surface(
                modifier = Modifier
                    .size(100.dp)
                    .scale(scale)
                    .alpha(alpha),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        icon,
                        contentDescription = "Media image",
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 3.dp
                )
            }
        }
    }
}

@Composable
private fun rememberShimmerAlphaState(reduceMotion: Boolean): State<Float> {
    if (reduceMotion) {
        return remember { mutableFloatStateOf(1f) }
    }
    val infiniteTransition = rememberInfiniteTransition(label = "shimmer")
    return infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmerAlpha"
    )
}

@Composable
private fun rememberShimmerBrush(
    baseColor: Color,
    reduceMotion: Boolean,
    vertical: Boolean = false
): Brush = remember(baseColor, reduceMotion, vertical) {
    val colors = if (reduceMotion) {
        listOf(baseColor, baseColor)
    } else {
        listOf(
            baseColor,
            baseColor.copy(alpha = baseColor.alpha * 0.5f),
            baseColor
        )
    }
    if (vertical) {
        Brush.verticalGradient(colors)
    } else {
        Brush.horizontalGradient(colors)
    }
}

/**
 * Shimmer loading effect for list items
 */
@Composable
fun ShimmerListItem(
    modifier: Modifier = Modifier
) {
    val reduceMotion = com.universalmedialibrary.ui.theme.LocalReduceMotion.current
    val shimmerAlphaState = rememberShimmerAlphaState(reduceMotion)
    val horizontalBrush = rememberShimmerBrush(
        baseColor = MaterialTheme.colorScheme.surfaceVariant,
        reduceMotion = reduceMotion
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .height(120.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Image placeholder
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .drawBehind {
                        drawRect(brush = horizontalBrush, alpha = shimmerAlphaState.value)
                    }
            )
            
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Title placeholder
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .height(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .drawBehind {
                            drawRect(brush = horizontalBrush, alpha = shimmerAlphaState.value)
                        }
                )
                
                // Subtitle placeholder
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .height(16.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .drawBehind {
                            drawRect(brush = horizontalBrush, alpha = shimmerAlphaState.value)
                        }
                )
                
                Spacer(modifier = Modifier.weight(1f))
                
                // Progress placeholder
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .drawBehind {
                            drawRect(brush = horizontalBrush, alpha = shimmerAlphaState.value)
                        }
                )
            }
        }
    }
}

/**
 * Grid shimmer loading effect
 */
@Composable
fun ShimmerGridItem(
    modifier: Modifier = Modifier
) {
    val reduceMotion = com.universalmedialibrary.ui.theme.LocalReduceMotion.current
    val shimmerAlphaState = rememberShimmerAlphaState(reduceMotion)
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val verticalBrush = rememberShimmerBrush(
        baseColor = surfaceVariant,
        reduceMotion = reduceMotion,
        vertical = true
    )
    val horizontalBrush = rememberShimmerBrush(
        baseColor = surfaceVariant,
        reduceMotion = reduceMotion,
        vertical = false
    )

    Card(
        modifier = modifier
            .width(160.dp)
            .height(240.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column {
            // Cover placeholder
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .drawBehind {
                        drawRect(brush = verticalBrush, alpha = shimmerAlphaState.value)
                    }
            )
            
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Title placeholder
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.8f)
                        .height(16.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .drawBehind {
                            drawRect(brush = horizontalBrush, alpha = shimmerAlphaState.value)
                        }
                )
                
                // Subtitle placeholder
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.6f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .drawBehind {
                            drawRect(brush = horizontalBrush, alpha = shimmerAlphaState.value)
                        }
                )
            }
        }
    }
}

/**
 * Loading screen with shimmer list
 */
@Composable
fun ShimmerLoadingList(
    itemCount: Int = 5,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(itemCount) {
            ShimmerListItem()
        }
    }
}

/**
 * Loading screen with shimmer grid
 */
@Composable
fun ShimmerLoadingGrid(
    columns: Int = 2,
    itemCount: Int = 6,
    modifier: Modifier = Modifier
) {
    // Simple vertical arrangement of rows
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat((itemCount + columns - 1) / columns) { rowIndex ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                repeat(columns) { colIndex ->
                    val index = rowIndex * columns + colIndex
                    if (index < itemCount) {
                        ShimmerGridItem(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
