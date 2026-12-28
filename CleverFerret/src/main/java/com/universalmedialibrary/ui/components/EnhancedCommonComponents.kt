package com.universalmedialibrary.ui.components

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1
import com.cleverferret.core.designsystem.theme.LocalSemanticTheme
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.universalmedialibrary.ui.media.theme.MediaColors

/**
 * Enhanced Common Components with Metallic Styling
 * 
 * Additional UI components that complement the existing StateCards.kt
 * Note: EmptyStateCard, InfoBanner, SectionHeader, and StatsCard exist in StateCards.kt
 */

@Immutable
internal data class BannerColors(
    val containerColor: Color,
    val iconColor: Color,
    val textColor: Color,
)

internal fun resolveBannerColors(
    type: BannerType,
    colorScheme: ColorScheme,
    semanticTheme: KthemeThemeAdapterV1.SemanticTheme? = null,
): BannerColors {
    val (container, rawContent) = resolveBannerPair(type, colorScheme, semanticTheme)
    val content = WcagContrastCorrector.resolveAccessibleContentColor(
        container = container,
        preferred = rawContent,
        minContrast = WcagContrastCorrector.MIN_TEXT_CONTRAST,
    )
    return BannerColors(
        containerColor = container,
        iconColor = content,
        textColor = content,
    )
}

private fun resolveBannerPair(
    type: BannerType,
    colorScheme: ColorScheme,
    semanticTheme: KthemeThemeAdapterV1.SemanticTheme?,
): Pair<Color, Color> {
    if (semanticTheme != null) {
        val (stateRole, contentRole) = when (type) {
            BannerType.INFO -> KthemeThemeAdapterV1.SemanticRole.STATE_INFO to
                KthemeThemeAdapterV1.SemanticRole.CONTENT_INFO
            BannerType.SUCCESS -> KthemeThemeAdapterV1.SemanticRole.STATE_SUCCESS to
                KthemeThemeAdapterV1.SemanticRole.CONTENT_SUCCESS
            BannerType.WARNING -> KthemeThemeAdapterV1.SemanticRole.STATE_WARNING to
                KthemeThemeAdapterV1.SemanticRole.CONTENT_WARNING
            BannerType.ERROR -> KthemeThemeAdapterV1.SemanticRole.STATE_ERROR to
                KthemeThemeAdapterV1.SemanticRole.CONTENT_ERROR
        }
        val stateColor = WcagContrastCorrector.parseHexColor(semanticTheme.color(stateRole))
        val contentColor = WcagContrastCorrector.parseHexColor(semanticTheme.color(contentRole))
        if (stateColor != null && contentColor != null) {
            return stateColor to contentColor
        }
    }
    val palette = MediaColors.MediaColorPalette.fromColorScheme(colorScheme)
    return when (type) {
        BannerType.INFO -> palette.info to palette.onInfo
        BannerType.SUCCESS -> palette.success to palette.onSuccess
        BannerType.WARNING -> palette.warning to palette.onWarning
        BannerType.ERROR -> palette.error to palette.onError
    }
}

/**
 * Enhanced Info Banner - dismissible notification/message banner with types
 */
@Composable
fun DismissibleInfoBanner(
    message: String,
    type: BannerType = BannerType.INFO,
    dismissible: Boolean = true,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var visible by remember { mutableStateOf(true) }
    val colorScheme = MaterialTheme.colorScheme
    val semanticTheme = LocalSemanticTheme.current
    val bannerColors = remember(type, colorScheme, semanticTheme) {
        resolveBannerColors(type, colorScheme, semanticTheme)
    }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = bannerColors.containerColor),
            shape = RoundedCornerShape(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = type.icon,
                    contentDescription = "Media image",
                    tint = bannerColors.iconColor,
                    modifier = Modifier.size(24.dp)
                )

                Spacer(modifier = Modifier.width(12.dp))

                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = bannerColors.textColor,
                    modifier = Modifier.weight(1f)
                )

                if (dismissible) {
                    IconButton(
                        onClick = {
                            visible = false
                            onDismiss?.invoke()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = bannerColors.iconColor
                        )
                    }
                }
            }
        }
    }
}

/**
 * Banner types for DismissibleInfoBanner
 */
enum class BannerType(
    val icon: ImageVector,
    val backgroundColor: Color,
    val iconColor: Color,
    val textColor: Color
) {
    INFO(
        icon = Icons.Default.Info,
        backgroundColor = MediaColors.Info,
        iconColor = MediaColors.OnInfo,
        textColor = MediaColors.OnInfo
    ),
    SUCCESS(
        icon = Icons.Default.CheckCircle,
        backgroundColor = MediaColors.Success,
        iconColor = MediaColors.OnSuccess,
        textColor = MediaColors.OnSuccess
    ),
    WARNING(
        icon = Icons.Default.Warning,
        backgroundColor = MediaColors.Warning,
        iconColor = MediaColors.OnWarning,
        textColor = MediaColors.OnWarning
    ),
    ERROR(
        icon = Icons.Default.Error,
        backgroundColor = MediaColors.Error,
        iconColor = MediaColors.OnError,
        textColor = MediaColors.OnError
    )
}

/**
 * Tag Chip - small chip for labels and categories
 */
@Composable
fun TagChip(
    label: String,
    color: Color = MaterialTheme.colorScheme.primaryContainer,
    onTextColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    onClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (onRemove != null) {
        // Use AssistChip when removable
        AssistChip(
            onClick = { onClick?.invoke() },
            label = {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium
                )
            },
            modifier = modifier,
            colors = AssistChipDefaults.assistChipColors(
                containerColor = color,
                labelColor = onTextColor
            ),
            trailingIcon = {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(18.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove",
                        tint = onTextColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        )
    } else {
        // Use SuggestionChip when not removable
        SuggestionChip(
            onClick = { onClick?.invoke() },
            label = {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium
                )
            },
            modifier = modifier,
            colors = SuggestionChipDefaults.suggestionChipColors(
                containerColor = color,
                labelColor = onTextColor
            )
        )
    }
}
