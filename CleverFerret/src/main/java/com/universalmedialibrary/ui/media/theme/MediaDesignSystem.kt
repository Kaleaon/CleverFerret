package com.universalmedialibrary.ui.media.theme

import androidx.compose.animation.core.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.universalmedialibrary.R

/**
 * CleverFerret Media-Centric Design System
 * 
 * A sophisticated, media-centric design system inspired by premium media apps's dark,
 * elegant aesthetic with rich accent colors and cinematic feel.
 */

// =============================================================================
// COLOR PALETTE
// =============================================================================

/**
 * Core media-centric color palette
 * Dark backgrounds with warm gold/orange accents for a premium feel
 */
object MediaColors {

    @Immutable
    data class QuickAccessCardAlphas(
        val border: Float,
        val chip: Float
    )
    /**
     * Alternative accent colors (static). These are used by optional accent-only themes
     * and should not be treated as the primary theme system.
     */
    object Themes {
        val MediaGold = Color(0xFFF2DF0D)   // Gold from mockup
        val FerretOrange = Color(0xFFFF6D00)
        val NetflixRed = Color(0xFFE50914)
        val SpotifyGreen = Color(0xFF1DB954)
        val PrimeBlue = Color(0xFF00A8E1)
        val DisneyBlue = Color(0xFF113CCF)
        val HBOPurple = Color(0xFF8800CC)
        val AppleWhite = Color(0xFFF5F5F7)
    }

    // -------------------------------------------------------------------------
    // Theme-synced tokens (non-composable to keep call-sites simple)
    //
    // These delegate to a single immutable [MediaColorPalette] updated synchronously
    // from the current MaterialTheme via [SyncWithMaterialTheme] before child
    // composition, avoiding a second recomposition pass and per-read Brush allocations.
    // -------------------------------------------------------------------------

    private const val ALPHA_HOVER = 0.9f
    private const val ALPHA_PRESSED = 0.8f
    private const val ALPHA_GLOW_DEFAULT = 0.25f
    private const val ALPHA_GLOW_SYNCED = 0.35f
    private const val ALPHA_TEXT_TERTIARY = 0.75f
    private const val ALPHA_TEXT_DISABLED = 0.45f
    private const val ALPHA_PROGRESS_UNWATCHED = 0.55f
    private const val ALPHA_FADE_MID = 0.7f
    private const val ALPHA_CARD_HOVER = 0.1f
    private const val ALPHA_HERO_LOW = 0.3f
    private const val ALPHA_HERO_HIGH = 0.8f
    private const val LIGHT_SURFACE_LUMINANCE = 0.5f

    @Suppress("MagicNumber")
    private val LightStatusSuccess = Color(0xFF1B5E20)
    @Suppress("MagicNumber")
    private val LightStatusWarning = Color(0xFF9A4D00)
    @Suppress("MagicNumber")
    private val LightStatusInfo = Color(0xFF0D47A1)
    @Suppress("MagicNumber")
    private val LightRatingAccent = Color(0xFF8C5A00)
    @Suppress("MagicNumber")
    private val LightStatusContent = Color(0xFFFFFFFF)

    @Suppress("MagicNumber")
    private val DarkStatusSuccess = Color(0xFF81C784)
    @Suppress("MagicNumber")
    private val DarkStatusSuccessContent = Color(0xFF003910)
    @Suppress("MagicNumber")
    private val DarkStatusWarning = Color(0xFFFFB74D)
    @Suppress("MagicNumber")
    private val DarkStatusWarningContent = Color(0xFF261900)
    @Suppress("MagicNumber")
    private val DarkStatusInfo = Color(0xFF64B5F6)
    @Suppress("MagicNumber")
    private val DarkStatusInfoContent = Color(0xFF001E38)
    @Suppress("MagicNumber")
    private val DarkRatingAccent = Color(0xFFFFD54F)
    @Suppress("MagicNumber")
    private val DarkRatingContent = Color(0xFF241A00)

    @Immutable
    internal data class MediaColorPalette(
        val background: Color,
        val backgroundElevated: Color,
        val backgroundSurface: Color,
        val backgroundHover: Color,
        val backgroundPressed: Color,
        val accentPrimary: Color,
        val accentSecondary: Color,
        val accentTertiary: Color,
        val accentGlow: Color,
        val textPrimary: Color,
        val textSecondary: Color,
        val textTertiary: Color,
        val textDisabled: Color,
        val textOnAccent: Color,
        val success: Color,
        val onSuccess: Color,
        val warning: Color,
        val onWarning: Color,
        val info: Color,
        val onInfo: Color,
        val error: Color,
        val onError: Color,
        val rating: Color,
        val onRating: Color,
        val progressBackground: Color,
        val progressUnwatched: Color,
        val border: Color,
        val divider: Color,
        val backgroundFade: Brush = Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                background.copy(alpha = ALPHA_FADE_MID),
                background
            )
        ),
        val cardHover: Brush = Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                accentPrimary.copy(alpha = ALPHA_CARD_HOVER)
            )
        ),
        val heroOverlay: Brush = Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                background.copy(alpha = ALPHA_HERO_LOW),
                background.copy(alpha = ALPHA_HERO_HIGH),
                background
            ),
            startY = 0f,
            endY = Float.POSITIVE_INFINITY
        ),
        val shimmer: Brush = Brush.horizontalGradient(
            colors = listOf(
                backgroundElevated,
                backgroundSurface,
                backgroundElevated
            )
        )
    ) {
        companion object {
            val Default = MediaColorPalette(
                background = Color(0xFF121212),
                backgroundElevated = Color(0xFF1E1E1E),
                backgroundSurface = Color(0xFF262626),
                backgroundHover = Color(0xFF333333),
                backgroundPressed = Color(0xFF404040),
                accentPrimary = Themes.MediaGold,
                accentSecondary = Color(0xFFBFAE00),
                accentTertiary = Color(0xFF9E8C05),
                accentGlow = Color(0xFFF2DF0D).copy(alpha = ALPHA_GLOW_DEFAULT),
                textPrimary = Color(0xFFFFFFFF),
                textSecondary = Color(0xFFB3B3B3),
                textTertiary = Color(0xFF808080),
                textDisabled = Color(0xFF5A5A5A),
                textOnAccent = Color(0xFF000000),
                success = DarkStatusSuccess,
                onSuccess = DarkStatusSuccessContent,
                warning = DarkStatusWarning,
                onWarning = DarkStatusWarningContent,
                info = DarkStatusInfo,
                onInfo = DarkStatusInfoContent,
                error = Color(0xFFF44336),
                onError = Color(0xFF000000),
                rating = DarkRatingAccent,
                onRating = DarkRatingContent,
                progressBackground = Color(0xFF3D3D3D),
                progressUnwatched = Color(0xFF666666),
                border = Color(0xFF404040),
                divider = Color(0xFF333333)
            )

            private fun resolveStatusPair(
                lightColor: Color,
                darkColor: Color,
                darkContent: Color,
                isLight: Boolean,
                referenceSurfaces: List<Color>,
            ): Pair<Color, Color> {
                val container = WcagContrastCorrector.adjustLightnessForContrast(
                    if (isLight) lightColor else darkColor,
                    referenceSurfaces,
                )
                val content = WcagContrastCorrector.resolveAccessibleContentColor(
                    container = container,
                    preferred = if (isLight) LightStatusContent else darkContent,
                )
                return container to content
            }

            fun fromColorScheme(scheme: ColorScheme): MediaColorPalette {
                val isLight = scheme.surface.luminance() >= LIGHT_SURFACE_LUMINANCE
                val referenceSurfaces = listOf(scheme.surface, scheme.background)
                val (success, onSuccess) = resolveStatusPair(
                    LightStatusSuccess, DarkStatusSuccess, DarkStatusSuccessContent, isLight, referenceSurfaces
                )
                val (warning, onWarning) = resolveStatusPair(
                    LightStatusWarning, DarkStatusWarning, DarkStatusWarningContent, isLight, referenceSurfaces
                )
                val (info, onInfo) = resolveStatusPair(
                    LightStatusInfo, DarkStatusInfo, DarkStatusInfoContent, isLight, referenceSurfaces
                )
                val (rating, onRating) = resolveStatusPair(
                    LightRatingAccent, DarkRatingAccent, DarkRatingContent, isLight, referenceSurfaces
                )
                val onError = WcagContrastCorrector.resolveAccessibleContentColor(
                    container = scheme.error,
                    preferred = scheme.onError,
                )
                return MediaColorPalette(
                    background = scheme.background,
                    backgroundElevated = scheme.surface,
                    backgroundSurface = scheme.surfaceVariant,
                    backgroundHover = scheme.surfaceVariant.copy(alpha = ALPHA_HOVER),
                    backgroundPressed = scheme.surfaceVariant.copy(alpha = ALPHA_PRESSED),
                    accentPrimary = scheme.primary,
                    accentSecondary = scheme.secondary,
                    accentTertiary = scheme.primaryContainer,
                    accentGlow = scheme.primary.copy(alpha = ALPHA_GLOW_SYNCED),
                    textPrimary = scheme.onBackground,
                    textSecondary = scheme.onSurfaceVariant,
                    textTertiary = scheme.onSurfaceVariant.copy(alpha = ALPHA_TEXT_TERTIARY),
                    textDisabled = scheme.onSurfaceVariant.copy(alpha = ALPHA_TEXT_DISABLED),
                    textOnAccent = scheme.onPrimary,
                    success = success,
                    onSuccess = onSuccess,
                    warning = warning,
                    onWarning = onWarning,
                    info = info,
                    onInfo = onInfo,
                    error = scheme.error,
                    onError = onError,
                    rating = rating,
                    onRating = onRating,
                    progressBackground = scheme.surfaceVariant,
                    progressUnwatched = scheme.onSurfaceVariant.copy(alpha = ALPHA_PROGRESS_UNWATCHED),
                    border = scheme.outline,
                    divider = scheme.outlineVariant
                )
            }
        }
    }

    private var currentPalette by mutableStateOf(MediaColorPalette.Default)
    private var lastSyncedScheme: ColorScheme? = null

    val Background: Color get() = currentPalette.background
    val BackgroundElevated: Color get() = currentPalette.backgroundElevated
    val BackgroundSurface: Color get() = currentPalette.backgroundSurface
    val BackgroundHover: Color get() = currentPalette.backgroundHover
    val BackgroundPressed: Color get() = currentPalette.backgroundPressed

    val AccentPrimary: Color get() = currentPalette.accentPrimary
    val AccentSecondary: Color get() = currentPalette.accentSecondary
    val AccentTertiary: Color get() = currentPalette.accentTertiary
    val AccentGlow: Color get() = currentPalette.accentGlow

    val TextPrimary: Color get() = currentPalette.textPrimary
    val TextSecondary: Color get() = currentPalette.textSecondary
    val TextTertiary: Color get() = currentPalette.textTertiary
    val TextDisabled: Color get() = currentPalette.textDisabled
    val TextOnAccent: Color get() = currentPalette.textOnAccent

    // Media Type Colors (for categorization)
    object MediaTypes {
        // User request: remove per-segment bright rainbow colors.
        // Keep a single coherent accent across the app chrome.
        val Book: Color get() = AccentPrimary
        val Audiobook: Color get() = AccentPrimary
        val Comic: Color get() = AccentPrimary
        val Music: Color get() = AccentPrimary
        val Podcast: Color get() = AccentPrimary
        val Movie: Color get() = AccentPrimary
        val TvShow: Color get() = AccentPrimary
        val Radio: Color get() = AccentPrimary
        val Document: Color get() = AccentPrimary
        val Fanfiction: Color get() = AccentPrimary
        val News: Color get() = AccentPrimary
    }

    // Status & Rating Colors (theme-synced via MediaColorPalette)
    val Success: Color get() = currentPalette.success
    val OnSuccess: Color get() = currentPalette.onSuccess
    val Warning: Color get() = currentPalette.warning
    val OnWarning: Color get() = currentPalette.onWarning
    val Info: Color get() = currentPalette.info
    val OnInfo: Color get() = currentPalette.onInfo
    val Error: Color get() = currentPalette.error
    val OnError: Color get() = currentPalette.onError
    val Rating: Color get() = currentPalette.rating
    val OnRating: Color get() = currentPalette.onRating

    // Progress Colors
    val ProgressBackground: Color get() = currentPalette.progressBackground
    val ProgressForeground: Color get() = AccentPrimary
    val ProgressUnwatched: Color get() = currentPalette.progressUnwatched

    // Border & Divider Colors
    val Border: Color get() = currentPalette.border
    val BorderFocused: Color get() = AccentPrimary
    val Divider: Color get() = currentPalette.divider

    // Gradient Backgrounds (cached per active palette)
    object Gradients {
        val backgroundFade: Brush get() = currentPalette.backgroundFade
        val cardHover: Brush get() = currentPalette.cardHover
        val heroOverlay: Brush get() = currentPalette.heroOverlay
        val shimmer: Brush get() = currentPalette.shimmer
    }

    internal fun updateFromColorScheme(scheme: ColorScheme) {
        if (lastSyncedScheme != scheme) {
            lastSyncedScheme = scheme
            currentPalette = MediaColorPalette.fromColorScheme(scheme)
        }
    }

    @Composable
    fun SyncWithMaterialTheme() {
        updateFromColorScheme(MaterialTheme.colorScheme)
    }

    @Composable
    fun quickAccessCardAlphas(
        surface: Color = MaterialTheme.colorScheme.surface,
        primary: Color = MaterialTheme.colorScheme.primary
    ): QuickAccessCardAlphas = remember(surface, primary) {
        computeQuickAccessCardAlphas(surface = surface, primary = primary)
    }
}

private const val QUICK_ACCESS_BORDER_MIN_CONTRAST = 1.3f
private const val QUICK_ACCESS_CHIP_MIN_CONTRAST = 1.6f
private const val QUICK_ACCESS_ALPHA_STEP = 0.01f

internal fun computeQuickAccessCardAlphas(
    surface: Color,
    primary: Color
): MediaColors.QuickAccessCardAlphas {
    val isLightSurface = surface.luminance() >= 0.5f
    val preferredBorderAlpha = if (isLightSurface) 0.26f else 0.14f
    val preferredChipAlpha = if (isLightSurface) 0.34f else 0.20f

    val borderAlpha = maxOf(
        preferredBorderAlpha,
        findAlphaForMinContrast(
            overlay = primary,
            surface = surface,
            minContrast = QUICK_ACCESS_BORDER_MIN_CONTRAST
        )
    )
    val chipAlpha = maxOf(
        preferredChipAlpha,
        findAlphaForMinContrast(
            overlay = primary,
            surface = surface,
            minContrast = QUICK_ACCESS_CHIP_MIN_CONTRAST
        )
    )

    return MediaColors.QuickAccessCardAlphas(
        border = borderAlpha.coerceIn(0f, 1f),
        chip = chipAlpha.coerceIn(0f, 1f)
    )
}

internal data class QuickAccessContrastRatios(
    val borderToSurface: Float,
    val chipToSurface: Float
)

internal fun computeQuickAccessContrastRatios(
    surface: Color,
    primary: Color,
    alphas: MediaColors.QuickAccessCardAlphas = computeQuickAccessCardAlphas(surface, primary)
): QuickAccessContrastRatios {
    val borderColor = primary.copy(alpha = alphas.border).compositeOver(surface)
    val chipColor = primary.copy(alpha = alphas.chip).compositeOver(surface)
    return QuickAccessContrastRatios(
        borderToSurface = contrastRatio(borderColor, surface),
        chipToSurface = contrastRatio(chipColor, surface)
    )
}

private fun findAlphaForMinContrast(
    overlay: Color,
    surface: Color,
    minContrast: Float
): Float {
    var alpha = 0f
    while (alpha <= 1f) {
        val blended = overlay.copy(alpha = alpha).compositeOver(surface)
        if (contrastRatio(blended, surface) >= minContrast) return alpha
        alpha += QUICK_ACCESS_ALPHA_STEP
    }
    return 1f
}

internal fun calculateContrastRatio(foreground: Color, background: Color): Float {
    val lighter = maxOf(foreground.luminance(), background.luminance())
    val darker = minOf(foreground.luminance(), background.luminance())
    return (lighter + 0.05f) / (darker + 0.05f)
}

private fun contrastRatio(foreground: Color, background: Color): Float = calculateContrastRatio(foreground, background)

// =============================================================================
// TYPOGRAPHY
// =============================================================================

/**
 * media-centric typography system
 * Clean, readable fonts optimized for media titles and descriptions
 */
object MediaTypography {
    
    // Font sizes following Plex's scale
    object Sizes {
        val Hero = 48.sp
        val Title = 32.sp
        val Headline = 24.sp
        val Subheadline = 20.sp
        val Body = 16.sp
        val BodySmall = 14.sp
        val Caption = 12.sp
        val Label = 11.sp
        val Micro = 10.sp
    }
    
    // Line heights
    object LineHeights {
        val Tight = 1.1f
        val Normal = 1.4f
        val Relaxed = 1.6f
    }
    
    // Font weights
    object Weights {
        val Thin = FontWeight.W200
        val Light = FontWeight.W300
        val Regular = FontWeight.W400
        val Medium = FontWeight.W500
        val SemiBold = FontWeight.W600
        val Bold = FontWeight.W700
        val Black = FontWeight.W900
    }
    
    // Text styles
    val Hero = TextStyle(
        fontSize = Sizes.Hero,
        fontWeight = Weights.Bold,
        lineHeight = 56.sp,
        letterSpacing = (-1).sp
    )
    
    val TitleLarge = TextStyle(
        fontSize = Sizes.Title,
        fontWeight = Weights.Bold,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp
    )
    
    val TitleMedium = TextStyle(
        fontSize = Sizes.Headline,
        fontWeight = Weights.SemiBold,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    )
    
    val TitleSmall = TextStyle(
        fontSize = Sizes.Subheadline,
        fontWeight = Weights.Medium,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    )
    
    val BodyLarge = TextStyle(
        fontSize = Sizes.Body,
        fontWeight = Weights.Regular,
        lineHeight = 24.sp,
        letterSpacing = 0.sp
    )
    
    val BodyMedium = TextStyle(
        fontSize = Sizes.BodySmall,
        fontWeight = Weights.Regular,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    )
    
    val BodySmall = TextStyle(
        fontSize = Sizes.Caption,
        fontWeight = Weights.Regular,
        lineHeight = 16.sp,
        letterSpacing = 0.sp
    )
    
    val LabelLarge = TextStyle(
        fontSize = Sizes.BodySmall,
        fontWeight = Weights.Medium,
        lineHeight = 20.sp,
        letterSpacing = 0.5.sp
    )
    
    val LabelMedium = TextStyle(
        fontSize = Sizes.Caption,
        fontWeight = Weights.Medium,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
    
    val LabelSmall = TextStyle(
        fontSize = Sizes.Label,
        fontWeight = Weights.Medium,
        lineHeight = 14.sp,
        letterSpacing = 0.5.sp
    )
    
    val Metadata = TextStyle(
        fontSize = Sizes.Caption,
        fontWeight = Weights.Regular,
        lineHeight = 16.sp,
        letterSpacing = 0.sp
    )
    
    val Badge = TextStyle(
        fontSize = Sizes.Micro,
        fontWeight = Weights.Bold,
        lineHeight = 12.sp,
        letterSpacing = 0.5.sp
    )
}

// =============================================================================
// SPACING & DIMENSIONS
// =============================================================================

/**
 * Consistent spacing system
 */
object MediaSpacing {
    // Base unit = 4dp
    val None = 0.dp
    val XXS = 2.dp
    val XS = 4.dp
    val SM = 8.dp
    val MD = 12.dp
    val LG = 16.dp
    val XL = 24.dp
    val XXL = 32.dp
    val XXXL = 48.dp
    val Huge = 64.dp
    
    // Screen padding
    val ScreenHorizontal = 20.dp
    val ScreenVertical = 16.dp
    
    // Card spacing
    val CardPadding = MD
    val CardGap = SM
    
    // Section spacing
    val SectionGap = XL
    val SectionPadding = LG
    
    // List spacing
    val ListItemGap = SM
    val ListSectionGap = LG
    
    // Grid spacing
    val GridGap = MD
    val GridItemGap = SM
}

/**
 * Consistent sizing
 */
object MediaSizes {
    // Navigation
    val SidebarWidth = 240.dp
    val SidebarCollapsedWidth = 72.dp
    val BottomBarHeight = 88.dp  // Increased from 80.dp for larger icons
    val TopBarHeight = 64.dp
    
    // Cards
    val CardSmall = 120.dp
    val CardMedium = 160.dp
    val CardLarge = 200.dp
    val CardXLarge = 280.dp
    
    // Card aspect ratios
    val PosterAspectRatio = 2f / 3f        // Movie/TV posters
    val CoverAspectRatio = 3f / 4f         // Book covers
    val SquareAspectRatio = 1f             // Album art
    val WidescreenAspectRatio = 16f / 9f   // Video thumbnails
    val BannerAspectRatio = 3f / 1f        // Wide banners
    
    // Icons
    val IconXS = 16.dp
    val IconSM = 20.dp
    val IconMD = 24.dp
    val IconLG = 32.dp
    val IconXL = 48.dp
    val IconHuge = 64.dp
    val IconAvatarCollapsed = 32.dp
    val IconAvatarExpanded = 40.dp
    val IndicatorDot = 5.dp
    
    // Buttons
    val ButtonHeightSmall = 32.dp
    val ButtonHeightMedium = 40.dp
    val ButtonHeightLarge = 48.dp
    val ButtonHeightXLarge = 56.dp
    
    // Avatars
    val AvatarSmall = 32.dp
    val AvatarMedium = 48.dp
    val AvatarLarge = 64.dp
    
    // Thumbnails
    val ThumbnailSmall = 48.dp
    val ThumbnailMedium = 64.dp
    val ThumbnailLarge = 80.dp
    
    // Progress
    val ProgressHeight = 3.dp
    val ProgressHeightThick = 6.dp
    
    // Hero sections
    val HeroHeight = 400.dp
    val HeroHeightCompact = 280.dp
    
    // Mini player
    val MiniPlayerHeight = 72.dp
    val BottomNavFadeWidth = 18.dp
    val BottomNavMinItemWidth = 80.dp
    val SidebarSelectionIndicatorWidth = 3.dp
    val SidebarSelectionIndicatorHeight = 24.dp
}

/**
 * Corner radii
 */
object MediaCorners {
    val None = 0.dp
    val XS = 4.dp
    val SM = 8.dp
    val MD = 12.dp
    val LG = 16.dp
    val XL = 24.dp
    val Full = 999.dp
    
    // Specific components
    val Card = SM
    val Button = SM
    val Dialog = LG
    val BottomSheet = XL
    val Chip = Full
    val SearchBar = Full
}

/**
 * Elevation/shadow levels
 */
object MediaElevation {
    val None = 0.dp
    val XS = 1.dp
    val SM = 2.dp
    val MD = 4.dp
    val LG = 8.dp
    val XL = 16.dp
    val XXL = 24.dp
}

// =============================================================================
// ANIMATION
// =============================================================================

/**
 * Animation constants and specs
 */
object MediaAnimations {
    // Durations
    object Duration {
        const val Instant = 0
        const val Fast = 150
        const val Normal = 250
        const val Slow = 400
        const val Slower = 600
        const val Slowest = 1000
    }
    
    // Easing curves
    val EaseOut = FastOutSlowInEasing
    val EaseIn = FastOutLinearInEasing
    val EaseInOut = LinearOutSlowInEasing
    val SpringSpec: SpringSpec<Float> = spring(
        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
        stiffness = androidx.compose.animation.core.Spring.StiffnessLow
    )
    
    // Transition specs
    val fadeSpec = tween<Float>(
        durationMillis = Duration.Normal,
        easing = EaseOut
    )
    
    val slideSpec = tween<Float>(
        durationMillis = Duration.Normal,
        easing = EaseOut
    )
    
    val scaleSpec: SpringSpec<Float> = spring(
        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
    )
}

// =============================================================================
// THEME COMPOSITION
// =============================================================================

/**
 * Material 3 color scheme based on mockup design
 * Pure dark (#121212) with gold accent (#f2df0d)
 */
private val DefaultMediaDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF2DF0D),            // Gold from mockup
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF9E8C05),   // Darker gold
    onPrimaryContainer = Color(0xFFFFFFFF),

    secondary = Color(0xFFBFAE00),          // primary-dark from mockup
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF1E1E1E), // surface-dark from mockup
    onSecondaryContainer = Color(0xFFFFFFFF),

    tertiary = Color(0xFFF2DF0D),
    onTertiary = Color(0xFF000000),
    tertiaryContainer = Color(0xFF1E1E1E),
    onTertiaryContainer = Color(0xFFFFFFFF),

    background = Color(0xFF121212),         // Pure dark from mockup
    onBackground = Color(0xFFFFFFFF),

    surface = Color(0xFF1E1E1E),            // surface-dark from mockup
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFB3B3B3),

    surfaceTint = Color(0xFFF2DF0D),
    inverseSurface = Color(0xFFFFFFFF),
    inverseOnSurface = Color(0xFF121212),
    inversePrimary = Color(0xFF9E8C05),

    error = Color(0xFFF44336),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF44336).copy(alpha = 0.2f),
    onErrorContainer = Color(0xFFF44336),

    outline = Color(0xFF404040),
    outlineVariant = Color(0xFF2A2A2A),
    scrim = Color.Black.copy(alpha = 0.6f)
)

/**
 * Plex-themed shapes
 */
val MediaShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(MediaCorners.XS),
    small = androidx.compose.foundation.shape.RoundedCornerShape(MediaCorners.SM),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(MediaCorners.MD),
    large = androidx.compose.foundation.shape.RoundedCornerShape(MediaCorners.LG),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(MediaCorners.XL)
)

// =============================================================================
// THEME PROVIDER
// =============================================================================

/**
 * Local composition for accessing Plex theme colors
 */
val LocalMediaColors = staticCompositionLocalOf { MediaColors }

/**
 * Accent theme configuration
 */
enum class MediaAccentTheme {
    MEDIA_GOLD,
    FERRET_ORANGE,
    NETFLIX_RED,
    SPOTIFY_GREEN,
    PRIME_BLUE,
    DISNEY_BLUE,
    HBO_PURPLE,
    CUSTOM
}

@Immutable
data class MediaAccentColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val glow: Color
)

val LocalMediaAccent = staticCompositionLocalOf {
    MediaAccentColors(
        primary = MediaColors.Themes.MediaGold,
        secondary = Color(0xFFF5B82E),
        tertiary = Color(0xFFCC8A00),
        glow = Color(0xFFFFD54F)
    )
}

/**
 * Get accent colors for a theme
 */
fun getAccentColors(theme: MediaAccentTheme, customColor: Color? = null): MediaAccentColors {
    return when (theme) {
        MediaAccentTheme.MEDIA_GOLD -> MediaAccentColors(
            primary = MediaColors.Themes.MediaGold,
            secondary = Color(0xFFBFAE00),   // primary-dark from mockup
            tertiary = Color(0xFF9E8C05),
            glow = Color(0xFFF2DF0D).copy(alpha = 0.25f)
        )
        MediaAccentTheme.FERRET_ORANGE -> MediaAccentColors(
            primary = MediaColors.Themes.FerretOrange,
            secondary = Color(0xFFFF8A50),
            tertiary = Color(0xFFE65100),
            glow = Color(0xFFFFAB40)
        )
        MediaAccentTheme.NETFLIX_RED -> MediaAccentColors(
            primary = MediaColors.Themes.NetflixRed,
            secondary = Color(0xFFFF4444),
            tertiary = Color(0xFFB20000),
            glow = Color(0xFFFF6666)
        )
        MediaAccentTheme.SPOTIFY_GREEN -> MediaAccentColors(
            primary = MediaColors.Themes.SpotifyGreen,
            secondary = Color(0xFF1ED760),
            tertiary = Color(0xFF0D9E40),
            glow = Color(0xFF4AE17D)
        )
        MediaAccentTheme.PRIME_BLUE -> MediaAccentColors(
            primary = MediaColors.Themes.PrimeBlue,
            secondary = Color(0xFF33B5E5),
            tertiary = Color(0xFF007BB8),
            glow = Color(0xFF66D9FF)
        )
        MediaAccentTheme.DISNEY_BLUE -> MediaAccentColors(
            primary = MediaColors.Themes.DisneyBlue,
            secondary = Color(0xFF2255FF),
            tertiary = Color(0xFF0A2A99),
            glow = Color(0xFF5577FF)
        )
        MediaAccentTheme.HBO_PURPLE -> MediaAccentColors(
            primary = MediaColors.Themes.HBOPurple,
            secondary = Color(0xFFAA33FF),
            tertiary = Color(0xFF6600AA),
            glow = Color(0xFFCC66FF)
        )
        MediaAccentTheme.CUSTOM -> MediaAccentColors(
            // Keep this helper non-composable; fall back to a static accent.
            primary = customColor ?: MediaColors.Themes.MediaGold,
            secondary = (customColor ?: MediaColors.Themes.MediaGold).copy(alpha = 0.8f),
            tertiary = (customColor ?: MediaColors.Themes.MediaGold).copy(alpha = 0.6f),
            glow = (customColor ?: MediaColors.Themes.MediaGold).copy(alpha = 0.4f)
        )
    }
}

/**
 * Plex Theme composable with accent customization
 * 
 * Note: Use MediaTheme from MediaThemes.kt for full theme preset support.
 * This function provides accent color customization on top of the base dark theme.
 */
@Composable
fun MediaAccentTheme(
    accentTheme: MediaAccentTheme = MediaAccentTheme.MEDIA_GOLD,
    customAccent: Color? = null,
    content: @Composable () -> Unit
) {
    val accentColors = remember(accentTheme, customAccent) {
        getAccentColors(accentTheme, customAccent)
    }
    
    val colorScheme = remember(accentColors) {
        DefaultMediaDarkColorScheme.copy(
            primary = accentColors.primary,
            onPrimary = if (accentColors.primary.luminance() > 0.5f)
                Color.Black else Color.White,
            primaryContainer = accentColors.tertiary,
            secondary = accentColors.secondary
        )
    }
    
    CompositionLocalProvider(
        LocalMediaColors provides MediaColors,
        LocalMediaAccent provides accentColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = MediaShapes,
            content = content
        )
    }
}
