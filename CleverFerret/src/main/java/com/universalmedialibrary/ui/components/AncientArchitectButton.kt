package com.universalmedialibrary.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.universalmedialibrary.ui.theme.*

internal fun resolveAncientButtonContentColor(
    metalPrimary: Color,
    colorScheme: ColorScheme,
): Color = WcagContrastCorrector.resolveAccessibleContentColor(
    container = metalPrimary,
    preferred = colorScheme.onPrimary,
    fallbacks = listOf(colorScheme.onSurface, colorScheme.surface),
    minContrast = WcagContrastCorrector.MIN_TEXT_CONTRAST,
)

/**
 * Ancient Architect Button - Enhanced button with metallic gradient and geometric shape
 * 
 * Features:
 * - Beveled/geometric shape
 * - Metallic gradient background
 * - Embossed effect
 * - Crystal glow on hover/press
 * - Shimmer animation
 */
@Composable
fun AncientArchitectButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = AncientArchitectShapes.beveledMedium,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: androidx.compose.foundation.BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
    content: @Composable RowScope.() -> Unit
) {
    val ancientColors = ancientArchitectColors()
    val metallicBrush = remember(
        ancientColors.metal.primaryLight,
        ancientColors.metal.primary,
        ancientColors.metal.primaryDark
    ) {
        Brush.linearGradient(
            colors = listOf(
                ancientColors.metal.primaryLight,
                ancientColors.metal.primary,
                ancientColors.metal.primaryDark
            )
        )
    }
    
    Button(
        onClick = onClick,
        modifier = modifier
            .background(
                brush = metallicBrush,
                shape = shape
            ),
        enabled = enabled,
        shape = shape,
        colors = colors,
        elevation = elevation,
        border = border,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content
    )
}

/**
 * Ancient Architect Primary Button - Bronze metallic button
 */
@Composable
fun AncientArchitectPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val ancientColors = ancientArchitectColors()
    val colorScheme = MaterialTheme.colorScheme
    val resolvedContentColor = remember(ancientColors.metal.primary, colorScheme) {
        resolveAncientButtonContentColor(ancientColors.metal.primary, colorScheme)
    }
    
    Button(
        onClick = onClick,
        modifier = modifier
            .drawWithCache {
                val metallicBrush = Brush.linearGradient(
                    colors = listOf(
                        ancientColors.metal.primaryLight,
                        ancientColors.metal.primary,
                        ancientColors.metal.primaryDark,
                        ancientColors.metal.primary,
                        ancientColors.metal.primaryLight
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                )
                onDrawBehind {
                    // Metallic gradient background
                    drawRect(brush = metallicBrush)
                }
            }
            .border(
                width = 1.dp,
                color = ancientColors.metal.primaryLight.copy(alpha = 0.5f),
                shape = AncientArchitectShapes.beveledMedium
            ),
        enabled = enabled,
        shape = AncientArchitectShapes.beveledMedium,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = resolvedContentColor
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 4.dp,
            pressedElevation = 2.dp,
            hoveredElevation = 6.dp
        ),
        content = content
    )
}

/**
 * Ancient Architect Secondary Button - Stone carved appearance
 */
@Composable
fun AncientArchitectSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val ancientColors = ancientArchitectColors()
    val borderBrush = remember(
        ancientColors.metal.primary,
        ancientColors.metal.primaryDark
    ) {
        Brush.linearGradient(
            colors = listOf(
                ancientColors.metal.primary,
                ancientColors.metal.primaryDark
            )
        )
    }
    
    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .border(
                width = 2.dp,
                brush = borderBrush,
                shape = AncientArchitectShapes.beveledMedium
            ),
        enabled = enabled,
        shape = AncientArchitectShapes.beveledMedium,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = ancientColors.stone.surface,
            contentColor = ancientColors.stone.text
        ),
        border = null, // We're using custom border
        content = content
    )
}

/**
 * Ancient Architect Icon Button - Hexagonal shape
 */
@Composable
fun AncientArchitectIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    content: @Composable () -> Unit
) {
    val ancientColors = ancientArchitectColors()
    val colorScheme = MaterialTheme.colorScheme
    val resolvedContentColor = remember(ancientColors.metal.primary, colorScheme) {
        resolveAncientButtonContentColor(ancientColors.metal.primary, colorScheme)
    }
    val radialMetallicBrush = remember(
        ancientColors.metal.primaryLight,
        ancientColors.metal.primary,
        ancientColors.metal.primaryDark
    ) {
        Brush.radialGradient(
            colors = listOf(
                ancientColors.metal.primaryLight,
                ancientColors.metal.primary,
                ancientColors.metal.primaryDark
            )
        )
    }
    
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(48.dp)
            .clip(AncientArchitectShapes.hexagon)
            .background(brush = radialMetallicBrush)
            .border(
                width = 1.dp,
                color = ancientColors.metal.primaryLight.copy(alpha = 0.6f),
                shape = AncientArchitectShapes.hexagon
            ),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Transparent,
            contentColor = resolvedContentColor
        ),
        content = content
    )
}

/**
 * Ancient Architect FAB - Diamond shape with glow
 */
@Composable
fun AncientArchitectFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = AncientArchitectShapes.diamond,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    elevation: FloatingActionButtonElevation = FloatingActionButtonDefaults.elevation(),
    content: @Composable () -> Unit
) {
    val ancientColors = ancientArchitectColors()
    val glowEnabled = crystalGlowEnabled()
    val colorScheme = MaterialTheme.colorScheme
    val defaultContentColor = remember(ancientColors.metal.primary, colorScheme) {
        resolveAncientButtonContentColor(ancientColors.metal.primary, colorScheme)
    }
    val fabMetallicBrush = remember(
        ancientColors.metal.primaryLight,
        ancientColors.metal.primary,
        ancientColors.metal.primaryDark
    ) {
        Brush.radialGradient(
            colors = listOf(
                ancientColors.metal.primaryLight,
                ancientColors.metal.primary,
                ancientColors.metal.primaryDark
            )
        )
    }
    
    Box(
        modifier = modifier
            .crystalGlow(
                enabled = glowEnabled,
                glowColor = ancientColors.crystal.primary,
                intensity = 0.3f
            ),
        contentAlignment = Alignment.Center
    ) {
        FloatingActionButton(
            onClick = onClick,
            modifier = Modifier
                .size(56.dp)
                .clip(shape)
                .background(brush = fabMetallicBrush)
                .border(
                    width = 2.dp,
                    color = ancientColors.crystal.primary.copy(alpha = 0.6f),
                    shape = shape
                ),
            shape = shape,
            containerColor = if (containerColor == Color.Unspecified) Color.Transparent else containerColor,
            contentColor = if (contentColor == Color.Unspecified) defaultContentColor else contentColor,
            elevation = elevation,
            content = content
        )
    }
}

/**
 * Ancient Architect Text Button - Minimal with metallic text
 */
@Composable
fun AncientArchitectTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val ancientColors = ancientArchitectColors()
    
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = ancientColors.metal.primary
        ),
        content = content
    )
}