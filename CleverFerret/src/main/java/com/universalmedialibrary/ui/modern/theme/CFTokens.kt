// CleverFerret · Modern UI Design Tokens
// Generated from kaleaon/ktheme JSON palettes. The values here are the source
// of truth for the modernized UI surface — all "modern" screens read tokens
// from CFTheme via LocalCFTokens.
// Adding a new ktheme = drop another CFPalette below + register in CFThemes.

package com.universalmedialibrary.ui.modern.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.CFLayout
import com.cleverferret.core.designsystem.theme.CFSpatialTokens
import com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.cleverferret.core.designsystem.tokens.DesignTokensV1
import com.universalmedialibrary.services.manga.source.MangaState
import com.universalmedialibrary.services.webfiction.DownloadStatus
import com.universalmedialibrary.services.webfiction.StoryStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

// ─── Domain status & player control tokens ─────────────────────────────
data class CFStatusColors(
    val completed: Color = Color(0xFF4CAF50),
    val ongoing: Color = Color(0xFF2196F3),
    val hiatus: Color = Color(0xFFFF9800),
    val cancelled: Color = Color(0xFFE57373),
    val downloading: Color = Color(0xFF00E5FF),
    val outdated: Color = Color(0xFFFFB74D),
    val failed: Color = Color(0xFFEF5350),
    val neutral: Color = Color(0xFFC9C5A8),
) {
    fun forStoryStatus(status: StoryStatus): Color = when (status) {
        StoryStatus.COMPLETED -> completed
        StoryStatus.ONGOING -> ongoing
        StoryStatus.HIATUS -> hiatus
        StoryStatus.CANCELLED -> cancelled
        StoryStatus.UNKNOWN -> neutral
        else -> neutral
    }

    fun forDownloadStatus(status: DownloadStatus): Color = when (status) {
        DownloadStatus.DOWNLOADED -> completed
        DownloadStatus.DOWNLOADING -> downloading
        DownloadStatus.OUTDATED -> outdated
        DownloadStatus.FAILED -> failed
        DownloadStatus.NOT_DOWNLOADED -> neutral
        else -> neutral
    }

    fun forMangaState(state: MangaState): Color = when (state) {
        MangaState.ONGOING -> ongoing
        MangaState.FINISHED -> completed
        MangaState.ABANDONED -> cancelled
        MangaState.PAUSED -> hiatus
        MangaState.UPCOMING -> ongoing
        MangaState.UNKNOWN -> neutral
        else -> neutral
    }
}

data class CFPlayerControls(
    val playButtonContainer: Color = Color(0xFFFFD166),
    val playButtonIcon: Color = Color(0xFF0E1D33),
    val controlIcon: Color = Color(0xFFF5EFD0),
    val secondaryControlContainer: Color = Color(0x33FFD166),
    val activeTrack: Color = Color(0xFFFFD166),
    val inactiveTrack: Color = Color(0x40F5EFD0),
    val thumb: Color = Color(0xFFFFD166),
    val activeAccent: Color = Color(0xFFFFD166),
    val surfaceOverlay: Color = Color(0xFF0E1D33),
    val sheetBackground: Color = Color(0xFF14233F),
)

// ─── Metal accent ─────────────────────────────────────────────────────────
// CleverFerret's signature: a 4-stop metallic brush used on the wordmark,
// big play button, mini-player progress, and Continue card progress bar.
// Mirrors the "metal" group in every ktheme JSON.
data class CFMetal(
    val shadow: Color,
    val base: Color,
    val highlight: Color,
    val shimmer: Color,
) {
    private val cachedBrush: Brush = Brush.linearGradient(
        0f to shadow, 0.45f to base, 0.85f to highlight, 1f to shimmer
    )

    fun brush(): Brush = cachedBrush
}

// ─── LCARS-only swatches ──────────────────────────────────────────────────
data class CFLcars(
    val peach: Color, val sand: Color, val mauve: Color,
    val lilac: Color, val salmon: Color, val plum: Color, val rust: Color,
)

// ─── Metro-only swatches ──────────────────────────────────────────────────
data class CFMetro(
    val cyan: Color, val blue: Color, val teal: Color,
    val magenta: Color, val crimson: Color, val orange: Color,
    val lime: Color, val violet: Color,
)

data class CFGridMinItemWidth(
    val quickAction: Dp = 100.dp,
    val poster: Dp = 160.dp,
    val squareCard: Dp = 140.dp,
    val dialogChip: Dp = 120.dp,
)

// Bundle of everything that isn't already in Material3's ColorScheme.
data class CFTokens(
    val id: String,
    val displayName: String,
    val layout: CFLayout,
    val metal: CFMetal,
    val lcars: CFLcars? = null,
    val metro: CFMetro? = null,
    val typography: FontFamily = FontFamily.Default,
    val status: CFStatusColors = CFStatusColors(),
    val playerControls: CFPlayerControls = CFPlayerControls(),
    val gridMinItemWidth: CFGridMinItemWidth = CFGridMinItemWidth(),
    val liveRegion: KthemeThemeAdapterV1.LiveRegionPolicy = KthemeThemeAdapterV1.LiveRegionPolicy(),
    val spatial: CFSpatialTokens = CFSpatialTokens.Default,
    val mediaCategories: CFMediaCategoryColors = CFMediaCategoryDefaults.darkPalette(),
    val placeholderCoverColors: List<Color> = emptyList(),
)

val LocalCFTokens = compositionLocalOf<CFTokens> {
    error("CFTokens not provided — wrap your composable in CFTheme")
}

// ─── Palettes (one per ktheme JSON) ──────────────────────────────────────

// Navy Gold — flagship
private val NavyGoldScheme = darkColorScheme(
    primary       = Color(0xFFFFD166),
    onPrimary     = Color(0xFF0E1D33),
    primaryContainer   = Color(0xFFB8924A),
    onPrimaryContainer = Color(0xFFFFF7E0),
    secondary     = Color(0xFFD4AF37),
    onSecondary   = Color(0xFF14233F),
    background    = Color(0xFF0E1D33),
    onBackground  = Color(0xFFF5EFD0),
    surface       = Color(0xFF14233F),
    onSurface     = Color(0xFFF5EFD0),
    surfaceVariant   = Color(0xFF1F2F4A),
    onSurfaceVariant = Color(0xFFC9C5A8),
    outline       = Color(0xFF7A6F3D),
    error         = Color(0xFFE57373),
    onError       = Color(0xFF14233F),
)
val NavyGoldTokens = CFTokens(
    id = "navy-gold",
    displayName = "Navy Gold",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color(0xFF7A5B1E),
        base      = Color(0xFFD4AF37),
        highlight = Color(0xFFFFE680),
        shimmer   = Color(0xFFFFFCE0),
    ),
    status = CFStatusColors(
        completed   = Color(0xFF4CAF50),
        ongoing     = Color(0xFF2196F3),
        hiatus      = Color(0xFFFF9800),
        cancelled   = Color(0xFFE57373),
        downloading = Color(0xFF00E5FF),
        outdated    = Color(0xFFFFB74D),
        failed      = Color(0xFFEF5350),
        neutral     = Color(0xFFC9C5A8),
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color(0xFFFFD166),
        playButtonIcon            = Color(0xFF0E1D33),
        controlIcon               = Color(0xFFF5EFD0),
        secondaryControlContainer = Color(0x33FFD166),
        activeTrack               = Color(0xFFFFD166),
        inactiveTrack             = Color(0x40F5EFD0),
        thumb                     = Color(0xFFFFD166),
        activeAccent              = Color(0xFFFFD166),
        surfaceOverlay            = Color(0xFF0E1D33),
        sheetBackground           = Color(0xFF14233F),
    ),
    mediaCategories = CFMediaCategoryDefaults.darkPalette(),
    placeholderCoverColors = listOf(
        Color(0xFFFFD166),
        Color(0xFFD4AF37),
        Color(0xFFB8924A),
        Color(0xFF7A5B1E),
        Color(0xFFFFE680),
        Color(0xFF1F2F4A),
        Color(0xFFC9C5A8),
        Color(0xFF14233F)
    ),
)

// Rose Gold
private val RoseGoldScheme = darkColorScheme(
    primary       = Color(0xFFE6B0A2),
    onPrimary     = Color(0xFF2A0E14),
    background    = Color(0xFF2A0E14),
    onBackground  = Color(0xFFF5DCD5),
    surface       = Color(0xFF3A1620),
    onSurface     = Color(0xFFF5DCD5),
    surfaceVariant   = Color(0xFF4A1F2A),
    onSurfaceVariant = Color(0xFFD9B5AB),
    outline       = Color(0xFF8C5060),
)
val RoseGoldTokens = CFTokens(
    id = "rose-gold",
    displayName = "Rose Gold",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color(0xFF8C4F4A),
        base      = Color(0xFFE6B0A2),
        highlight = Color(0xFFF5D4C8),
        shimmer   = Color(0xFFFFEDE5),
    ),
    status = CFStatusColors(
        completed   = Color(0xFF81C784),
        ongoing     = Color(0xFFE6B0A2),
        hiatus      = Color(0xFFFFB74D),
        cancelled   = Color(0xFFE57373),
        downloading = Color(0xFF4DD0E1),
        outdated    = Color(0xFFFFB74D),
        failed      = Color(0xFFE57373),
        neutral     = Color(0xFFD9B5AB),
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color(0xFFE6B0A2),
        playButtonIcon            = Color(0xFF2A0E14),
        controlIcon               = Color(0xFFF5DCD5),
        secondaryControlContainer = Color(0x33E6B0A2),
        activeTrack               = Color(0xFFE6B0A2),
        inactiveTrack             = Color(0x40F5DCD5),
        thumb                     = Color(0xFFE6B0A2),
        activeAccent              = Color(0xFFE6B0A2),
        surfaceOverlay            = Color(0xFF2A0E14),
        sheetBackground           = Color(0xFF3A1620),
    ),
)

// Emerald Silver
private val EmeraldSilverScheme = darkColorScheme(
    primary       = Color(0xFFCDD3D6),
    onPrimary     = Color(0xFF0A1F18),
    background    = Color(0xFF0A1F18),
    onBackground  = Color(0xFFE0EAE5),
    surface       = Color(0xFF143028),
    onSurface     = Color(0xFFE0EAE5),
    surfaceVariant   = Color(0xFF1E4136),
    onSurfaceVariant = Color(0xFFB5C2BC),
    outline       = Color(0xFF5E7A70),
)
val EmeraldSilverTokens = CFTokens(
    id = "emerald-silver",
    displayName = "Emerald Silver",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color(0xFF6E7478),
        base      = Color(0xFFB8BEC2),
        highlight = Color(0xFFE5E9EC),
        shimmer   = Color(0xFFFFFFFF),
    ),
    status = CFStatusColors(
        completed   = Color(0xFF66BB6A),
        ongoing     = Color(0xFF4FC3F7),
        hiatus      = Color(0xFFFFB74D),
        cancelled   = Color(0xFFEF5350),
        downloading = Color(0xFF26C6DA),
        outdated    = Color(0xFFFFB74D),
        failed      = Color(0xFFEF5350),
        neutral     = Color(0xFFB5C2BC),
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color(0xFFCDD3D6),
        playButtonIcon            = Color(0xFF0A1F18),
        controlIcon               = Color(0xFFE0EAE5),
        secondaryControlContainer = Color(0x33CDD3D6),
        activeTrack               = Color(0xFFCDD3D6),
        inactiveTrack             = Color(0x40E0EAE5),
        thumb                     = Color(0xFFCDD3D6),
        activeAccent              = Color(0xFFCDD3D6),
        surfaceOverlay            = Color(0xFF0A1F18),
        sheetBackground           = Color(0xFF143028),
    ),
)

// Midnight Amber
private val MidnightAmberScheme = darkColorScheme(
    primary       = Color(0xFFFFA94D),
    onPrimary     = Color(0xFF1A0E05),
    background    = Color(0xFF0A0608),
    onBackground  = Color(0xFFF0E5D8),
    surface       = Color(0xFF14100D),
    onSurface     = Color(0xFFF0E5D8),
    surfaceVariant   = Color(0xFF1F1814),
    onSurfaceVariant = Color(0xFFB8A795),
    outline       = Color(0xFF6B5640),
)
val MidnightAmberTokens = CFTokens(
    id = "midnight-amber",
    displayName = "Midnight Amber",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color(0xFF8C5A1F),
        base      = Color(0xFFFFA94D),
        highlight = Color(0xFFFFCB80),
        shimmer   = Color(0xFFFFE6BF),
    ),
    status = CFStatusColors(
        completed   = Color(0xFF81C784),
        ongoing     = Color(0xFFFFA94D),
        hiatus      = Color(0xFFFFB74D),
        cancelled   = Color(0xFFE57373),
        downloading = Color(0xFFFFA94D),
        outdated    = Color(0xFFFFB74D),
        failed      = Color(0xFFE57373),
        neutral     = Color(0xFFB8A795),
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color(0xFFFFA94D),
        playButtonIcon            = Color(0xFF1A0E05),
        controlIcon               = Color(0xFFF0E5D8),
        secondaryControlContainer = Color(0x33FFA94D),
        activeTrack               = Color(0xFFFFA94D),
        inactiveTrack             = Color(0x40F0E5D8),
        thumb                     = Color(0xFFFFA94D),
        activeAccent              = Color(0xFFFFA94D),
        surfaceOverlay            = Color(0xFF0A0608),
        sheetBackground           = Color(0xFF14100D),
    ),
)

// Paper & Ink (light reader)
private val PaperInkScheme = lightColorScheme(
    primary       = Color(0xFF2C2C2C),
    onPrimary     = Color(0xFFFAF9F6),
    background    = Color(0xFFF0F0EB),
    onBackground  = Color(0xFF2C2C2C),
    surface       = Color(0xFFFAF9F6),
    onSurface     = Color(0xFF2C2C2C),
    surfaceVariant   = Color(0xFFEBEAE4),
    onSurfaceVariant = Color(0xFF595959),
    outline       = Color(0xFFC9C9C9),
)
val PaperInkTokens = CFTokens(
    id = "paper-ink",
    displayName = "Paper & Ink",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color(0xFF454545),
        base      = Color(0xFF9A9A9A),
        highlight = Color(0xFFD6D6D6),
        shimmer   = Color(0xFFFFFFFF),
    ),
    status = CFStatusColors(
        completed   = Color(0xFF2E7D32),
        ongoing     = Color(0xFF1565C0),
        hiatus      = Color(0xFFEF6C00),
        cancelled   = Color(0xFFC62828),
        downloading = Color(0xFF00838F),
        outdated    = Color(0xFFEF6C00),
        failed      = Color(0xFFC62828),
        neutral     = Color(0xFF595959),
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color(0xFF2C2C2C),
        playButtonIcon            = Color(0xFFFAF9F6),
        controlIcon               = Color(0xFF2C2C2C),
        secondaryControlContainer = Color(0x1F2C2C2C),
        activeTrack               = Color(0xFF2C2C2C),
        inactiveTrack             = Color(0x332C2C2C),
        thumb                     = Color(0xFF2C2C2C),
        activeAccent              = Color(0xFF2C2C2C),
        surfaceOverlay            = Color(0xFFF0F0EB),
        sheetBackground           = Color(0xFFFAF9F6),
    ),
    mediaCategories = CFMediaCategoryDefaults.lightPalette(),
    placeholderCoverColors = listOf(
        Color(0xFF2C2C2C),
        Color(0xFF595959),
        Color(0xFF9A9A9A),
        Color(0xFF454545),
        Color(0xFFD6D6D6),
        Color(0xFFEBEAE4),
        Color(0xFFC9C9C9),
        Color(0xFFFAF9F6)
    ),
)

// Neo-Noir Neon
private val NeoNoirScheme = darkColorScheme(
    primary       = Color(0xFFFF2EAA),
    onPrimary     = Color(0xFF080014),
    background    = Color(0xFF080014),
    onBackground  = Color(0xFFE6E6FA),
    surface       = Color(0xFF120A24),
    onSurface     = Color(0xFFE6E6FA),
    surfaceVariant   = Color(0xFF1F1538),
    onSurfaceVariant = Color(0xFFA89FCC),
    outline       = Color(0xFF55438C),
)
val NeoNoirTokens = CFTokens(
    id = "neo-noir-neon",
    displayName = "Neo-Noir Neon",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color(0xFF6B0E66),
        base      = Color(0xFFFF2EAA),
        highlight = Color(0xFFFF80D4),
        shimmer   = Color(0xFF00F0FF),
    ),
)

// LCARS — overrides layout
private val LcarsScheme = darkColorScheme(
    primary       = Color(0xFFF2A65A),
    onPrimary     = Color(0xFF000000),
    background    = Color(0xFF000000),
    onBackground  = Color(0xFFF3E9FF),
    surface       = Color(0xFF000000),
    onSurface     = Color(0xFFFFCC99),
    surfaceVariant   = Color(0xFF1C132A),
    onSurfaceVariant = Color(0xFFD0B3E6),
    outline       = Color(0xFF3D2F5C),
)
val LcarsTokens = CFTokens(
    id = "lcars",
    displayName = "LCARS",
    layout = CFLayout.Lcars,
    metal = CFMetal(
        shadow    = Color(0xFFA85C2E),
        base      = Color(0xFFF2A65A),
        highlight = Color(0xFFFFCB80),
        shimmer   = Color(0xFFFFE6BF),
    ),
    lcars = CFLcars(
        peach  = Color(0xFFF2A65A),
        sand   = Color(0xFFFFCC66),
        mauve  = Color(0xFFC5678D),
        lilac  = Color(0xFFCC99CC),
        salmon = Color(0xFFFF6B6B),
        plum   = Color(0xFF9966CC),
        rust   = Color(0xFFCC6600),
    ),
)

// Metro
private val MetroScheme = darkColorScheme(
    primary       = Color(0xFF00B7C3),
    onPrimary     = Color(0xFFFFFFFF),
    background    = Color(0xFF000000),
    onBackground  = Color(0xFFFFFFFF),
    surface       = Color(0xFF000000),
    onSurface     = Color(0xFFFFFFFF),
    surfaceVariant   = Color(0xFF1A1A1A),
    onSurfaceVariant = Color(0xFFB3B3B3),
    outline       = Color(0xFF333333),
)
val MetroTokens = CFTokens(
    id = "metro",
    displayName = "Windows Phone Metro",
    layout = CFLayout.Metro,
    metal = CFMetal(
        shadow    = Color(0xFF4A4A48),
        base      = Color(0xFF878681),
        highlight = Color(0xFFBDBBB8),
        shimmer   = Color(0xFFD0CFCC),
    ),
    metro = CFMetro(
        cyan    = Color(0xFF00B7C3),
        blue    = Color(0xFF0078D7),
        teal    = Color(0xFF00B294),
        magenta = Color(0xFFEC008C),
        crimson = Color(0xFFE81123),
        orange  = Color(0xFFFA6800),
        lime    = Color(0xFFA4C400),
        violet  = Color(0xFF6B69D6),
    ),
)

// E-Ink (Monochrome)
private val EInkScheme = lightColorScheme(
    primary          = Color.Black,
    onPrimary        = Color.White,
    background       = Color.White,
    onBackground     = Color.Black,
    surface          = Color.White,
    onSurface        = Color.Black,
    surfaceVariant   = Color(0xFFE0E0E0),
    onSurfaceVariant = Color.Black,
    outline          = Color.Black,
)
val EInkTokens = CFTokens(
    id = "e-ink",
    displayName = "E-Ink Monochrome",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color.DarkGray,
        base      = Color.Black,
        highlight = Color.Gray,
        shimmer   = Color.LightGray,
    ),
    status = CFStatusColors(
        completed   = Color.Black,
        ongoing     = Color.Black,
        hiatus      = Color.Black,
        cancelled   = Color.Black,
        downloading = Color.Black,
        outdated    = Color.Black,
        failed      = Color.Black,
        neutral     = Color.Black,
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color.Black,
        playButtonIcon            = Color.White,
        controlIcon               = Color.Black,
        secondaryControlContainer = Color(0x22000000),
        activeTrack               = Color.Black,
        inactiveTrack             = Color.Gray,
        thumb                     = Color.Black,
        activeAccent              = Color.Black,
        surfaceOverlay            = Color.White,
        sheetBackground           = Color.White,
    ),
    mediaCategories = CFMediaCategoryDefaults.lightPalette(),
    placeholderCoverColors = listOf(
        Color.Black,
        Color.DarkGray,
        Color.Gray,
        Color.LightGray,
        Color(0xFFE0E0E0),
        Color.White
    ),
)

// High Contrast
private val HighContrastScheme = darkColorScheme(
    primary          = Color.Yellow,
    onPrimary        = Color.Black,
    background       = Color.Black,
    onBackground     = Color.White,
    surface          = Color.Black,
    onSurface        = Color.White,
    surfaceVariant   = Color(0xFF1C1C1C),
    onSurfaceVariant = Color.White,
    outline          = Color.Yellow,
)
val HighContrastTokens = CFTokens(
    id = "high-contrast",
    displayName = "High Contrast",
    layout = CFLayout.Compose,
    metal = CFMetal(
        shadow    = Color.Yellow,
        base      = Color.Yellow,
        highlight = Color.White,
        shimmer   = Color.White,
    ),
    status = CFStatusColors(
        completed   = Color(0xFF00FF00),
        ongoing     = Color(0xFF00FFFF),
        hiatus      = Color(0xFFFFFF00),
        cancelled   = Color(0xFFFF0000),
        downloading = Color(0xFF00FFFF),
        outdated    = Color(0xFFFFFF00),
        failed      = Color(0xFFFF0000),
        neutral     = Color.White,
    ),
    playerControls = CFPlayerControls(
        playButtonContainer       = Color.Yellow,
        playButtonIcon            = Color.Black,
        controlIcon               = Color.White,
        secondaryControlContainer = Color(0x44FFFFFF),
        activeTrack               = Color.Yellow,
        inactiveTrack             = Color.Gray,
        thumb                     = Color.Yellow,
        activeAccent              = Color.Yellow,
        surfaceOverlay            = Color.Black,
        sheetBackground           = Color.Black,
    ),
    mediaCategories = CFMediaCategoryDefaults.highContrastPalette(),
    placeholderCoverColors = listOf(
        Color.Yellow,
        Color.Cyan,
        Color.Magenta,
        Color.Green,
        Color(0xFFFF5252),
        Color.White
    ),
)

// ─── Theme registry & Dynamic Loader ─────────────────────────────────────
data class CFPalette(val scheme: ColorScheme, val tokens: CFTokens)

@Serializable
data class KthemeMetadataDto(
    val id: String = "unknown",
    val name: String = "Unknown Theme",
    val description: String = "",
    val author: String = "Ktheme",
    val version: String = "1.0.0",
    val tags: List<String> = emptyList()
)

@Serializable
data class KthemeColorSchemeDto(
    val primary: String? = null,
    val onPrimary: String? = null,
    val primaryContainer: String? = null,
    val onPrimaryContainer: String? = null,
    val secondary: String? = null,
    val onSecondary: String? = null,
    val secondaryContainer: String? = null,
    val onSecondaryContainer: String? = null,
    val tertiary: String? = null,
    val onTertiary: String? = null,
    val tertiaryContainer: String? = null,
    val onTertiaryContainer: String? = null,
    val background: String? = null,
    val onBackground: String? = null,
    val surface: String? = null,
    val onSurface: String? = null,
    val surfaceVariant: String? = null,
    val onSurfaceVariant: String? = null,
    val outline: String? = null,
    val outlineVariant: String? = null,
    val scrim: String? = null,
    val error: String? = null,
    val onError: String? = null,
    val errorContainer: String? = null,
    val onErrorContainer: String? = null,
    val inverseSurface: String? = null,
    val inverseOnSurface: String? = null,
    val inversePrimary: String? = null
)

@Serializable
data class KthemeMetallicGradientDto(
    val base: String? = null,
    val highlight: String? = null,
    val shadow: String? = null,
    val shimmer: String? = null
)

@Serializable
data class KthemeMetallicEffectDto(
    val enabled: Boolean = false,
    val variant: String = "",
    val gradient: KthemeMetallicGradientDto? = null,
    val intensity: Float = 1.0f
)

@Serializable
data class KthemeEffectsDto(
    val metallic: KthemeMetallicEffectDto? = null
)

@Serializable
data class KthemeLiveRegionDto(
    val mode: String = "polite",
    val atomic: Boolean = true,
    val relevant: String = "all"
)

@Serializable
data class KthemeAccessibilityDto(
    val liveRegion: KthemeLiveRegionDto? = null
)

@Serializable
data class KthemeLayoutDto(
    val accessibility: KthemeAccessibilityDto? = null
)

@Serializable
data class KthemeAdaptationDto(
    val layout: KthemeLayoutDto? = null
)

@Serializable
data class KthemeSpatialTargetBoundsDto(
    val minMobile: JsonPrimitive? = null,
    val minDesktop: JsonPrimitive? = null,
    val height: JsonPrimitive? = null,
    val width: JsonPrimitive? = null
)

@Serializable
data class KthemeSpatialPaddingDto(
    val compact: JsonPrimitive? = null,
    val coarse: JsonPrimitive? = null
)

@Serializable
data class KthemeSpatialDto(
    val minTargetHeight: JsonPrimitive? = null,
    val minTargetWidth: JsonPrimitive? = null,
    val touchTargetMinMobile: JsonPrimitive? = null,
    val touchTargetMinDesktop: JsonPrimitive? = null,
    val touchPaddingCompact: JsonPrimitive? = null,
    val touchPaddingCoarse: JsonPrimitive? = null,
    val targetBounds: KthemeSpatialTargetBoundsDto? = null,
    val padding: KthemeSpatialPaddingDto? = null
)

@Serializable
data class KthemeTokensDto(
    val spatial: KthemeSpatialDto? = null
)

@Serializable
data class KthemeThemeDefinitionDto(
    val schemaVersion: Int = 1,
    val metadata: KthemeMetadataDto = KthemeMetadataDto(),
    val darkMode: Boolean = true,
    val colorScheme: KthemeColorSchemeDto = KthemeColorSchemeDto(),
    val effects: KthemeEffectsDto? = null,
    val adaptation: KthemeAdaptationDto? = null,
    val spatial: KthemeSpatialDto? = null,
    val tokens: KthemeTokensDto? = null
)

private fun hexToColor(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    val cleanHex = hex.removePrefix("#")
    return try {
        val longVal = cleanHex.toLong(16)
        if (cleanHex.length == 6) {
            Color((longVal or 0xFF000000L).toInt())
        } else if (cleanHex.length == 8) {
            Color(longVal.toInt())
        } else {
            fallback
        }
    } catch (_: Exception) {
        fallback
    }
}

fun KthemeThemeDefinitionDto.toCFPalette(): CFPalette {
    val id = metadata.id.ifBlank { "unknown" }
    val isDark = darkMode

    val baseScheme = if (isDark) {
        if (id == "navy-gold") NavyGoldScheme else darkColorScheme()
    } else {
        if (id == "paper-ink") PaperInkScheme else lightColorScheme()
    }

    val rawScheme = if (isDark) {
        darkColorScheme(
            primary = hexToColor(colorScheme.primary, baseScheme.primary),
            onPrimary = hexToColor(colorScheme.onPrimary, baseScheme.onPrimary),
            primaryContainer = hexToColor(colorScheme.primaryContainer, baseScheme.primaryContainer),
            onPrimaryContainer = hexToColor(colorScheme.onPrimaryContainer, baseScheme.onPrimaryContainer),
            secondary = hexToColor(colorScheme.secondary, baseScheme.secondary),
            onSecondary = hexToColor(colorScheme.onSecondary, baseScheme.onSecondary),
            secondaryContainer = hexToColor(colorScheme.secondaryContainer, baseScheme.secondaryContainer),
            onSecondaryContainer = hexToColor(colorScheme.onSecondaryContainer, baseScheme.onSecondaryContainer),
            tertiary = hexToColor(colorScheme.tertiary, baseScheme.tertiary),
            onTertiary = hexToColor(colorScheme.onTertiary, baseScheme.onTertiary),
            tertiaryContainer = hexToColor(colorScheme.tertiaryContainer, baseScheme.tertiaryContainer),
            onTertiaryContainer = hexToColor(colorScheme.onTertiaryContainer, baseScheme.onTertiaryContainer),
            background = hexToColor(colorScheme.background, baseScheme.background),
            onBackground = hexToColor(colorScheme.onBackground, baseScheme.onBackground),
            surface = hexToColor(colorScheme.surface, baseScheme.surface),
            onSurface = hexToColor(colorScheme.onSurface, baseScheme.onSurface),
            surfaceVariant = hexToColor(colorScheme.surfaceVariant, baseScheme.surfaceVariant),
            onSurfaceVariant = hexToColor(colorScheme.onSurfaceVariant, baseScheme.onSurfaceVariant),
            outline = hexToColor(colorScheme.outline, baseScheme.outline),
            outlineVariant = hexToColor(colorScheme.outlineVariant, baseScheme.outlineVariant),
            scrim = hexToColor(colorScheme.scrim, baseScheme.scrim),
            error = hexToColor(colorScheme.error, baseScheme.error),
            onError = hexToColor(colorScheme.onError, baseScheme.onError),
            errorContainer = hexToColor(colorScheme.errorContainer, baseScheme.errorContainer),
            onErrorContainer = hexToColor(colorScheme.onErrorContainer, baseScheme.onErrorContainer),
            inverseSurface = hexToColor(colorScheme.inverseSurface, baseScheme.inverseSurface),
            inverseOnSurface = hexToColor(colorScheme.inverseOnSurface, baseScheme.inverseOnSurface),
            inversePrimary = hexToColor(colorScheme.inversePrimary, baseScheme.inversePrimary)
        )
    } else {
        lightColorScheme(
            primary = hexToColor(colorScheme.primary, baseScheme.primary),
            onPrimary = hexToColor(colorScheme.onPrimary, baseScheme.onPrimary),
            primaryContainer = hexToColor(colorScheme.primaryContainer, baseScheme.primaryContainer),
            onPrimaryContainer = hexToColor(colorScheme.onPrimaryContainer, baseScheme.onPrimaryContainer),
            secondary = hexToColor(colorScheme.secondary, baseScheme.secondary),
            onSecondary = hexToColor(colorScheme.onSecondary, baseScheme.onSecondary),
            secondaryContainer = hexToColor(colorScheme.secondaryContainer, baseScheme.secondaryContainer),
            onSecondaryContainer = hexToColor(colorScheme.onSecondaryContainer, baseScheme.onSecondaryContainer),
            tertiary = hexToColor(colorScheme.tertiary, baseScheme.tertiary),
            onTertiary = hexToColor(colorScheme.onTertiary, baseScheme.onTertiary),
            tertiaryContainer = hexToColor(colorScheme.tertiaryContainer, baseScheme.tertiaryContainer),
            onTertiaryContainer = hexToColor(colorScheme.onTertiaryContainer, baseScheme.onTertiaryContainer),
            background = hexToColor(colorScheme.background, baseScheme.background),
            onBackground = hexToColor(colorScheme.onBackground, baseScheme.onBackground),
            surface = hexToColor(colorScheme.surface, baseScheme.surface),
            onSurface = hexToColor(colorScheme.onSurface, baseScheme.onSurface),
            surfaceVariant = hexToColor(colorScheme.surfaceVariant, baseScheme.surfaceVariant),
            onSurfaceVariant = hexToColor(colorScheme.onSurfaceVariant, baseScheme.onSurfaceVariant),
            outline = hexToColor(colorScheme.outline, baseScheme.outline),
            outlineVariant = hexToColor(colorScheme.outlineVariant, baseScheme.outlineVariant),
            scrim = hexToColor(colorScheme.scrim, baseScheme.scrim),
            error = hexToColor(colorScheme.error, baseScheme.error),
            onError = hexToColor(colorScheme.onError, baseScheme.onError),
            errorContainer = hexToColor(colorScheme.errorContainer, baseScheme.errorContainer),
            onErrorContainer = hexToColor(colorScheme.onErrorContainer, baseScheme.onErrorContainer),
            inverseSurface = hexToColor(colorScheme.inverseSurface, baseScheme.inverseSurface),
            inverseOnSurface = hexToColor(colorScheme.inverseOnSurface, baseScheme.inverseOnSurface),
            inversePrimary = hexToColor(colorScheme.inversePrimary, baseScheme.inversePrimary)
        )
    }
    val scheme = WcagContrastCorrector.ensureOutlineContrast(rawScheme)

    val grad = effects?.metallic?.gradient
    val primaryColor = scheme.primary
    val metal = CFMetal(
        shadow = hexToColor(grad?.shadow, primaryColor),
        base = hexToColor(grad?.base, primaryColor),
        highlight = hexToColor(grad?.highlight, primaryColor),
        shimmer = hexToColor(grad?.shimmer, primaryColor)
    )

    val layoutType = when (id.lowercase()) {
        "lcars" -> CFLayout.Lcars
        "metro", "windows-phone-metro" -> CFLayout.Metro
        else -> CFLayout.Compose
    }

    val liveReg = adaptation?.layout?.accessibility?.liveRegion
    val livePolicy = KthemeThemeAdapterV1.LiveRegionPolicy(
        mode = liveReg?.mode ?: "polite",
        atomic = liveReg?.atomic ?: true,
        relevant = liveReg?.relevant ?: "all"
    )
    val spatialDto = spatial ?: tokens?.spatial
    val spatialDefaults = CFSpatialTokens.Default
    val spatialTokens = if (spatialDto == null) {
        spatialDefaults
    } else {
        CFSpatialTokens(
            touchTargetMinMobileDp = DesignTokensV1.parseSpatialDp(
                (spatialDto.touchTargetMinMobile ?: spatialDto.targetBounds?.minMobile ?: spatialDto.minTargetHeight)?.content,
                spatialDefaults.touchTargetMinMobileDp
            ),
            touchTargetMinDesktopDp = DesignTokensV1.parseSpatialDp(
                (spatialDto.touchTargetMinDesktop ?: spatialDto.targetBounds?.minDesktop)?.content,
                spatialDefaults.touchTargetMinDesktopDp
            ),
            touchPaddingCompactDp = DesignTokensV1.parseSpatialDp(
                (spatialDto.touchPaddingCompact ?: spatialDto.padding?.compact)?.content,
                spatialDefaults.touchPaddingCompactDp
            ),
            touchPaddingCoarseDp = DesignTokensV1.parseSpatialDp(
                (spatialDto.touchPaddingCoarse ?: spatialDto.padding?.coarse)?.content,
                spatialDefaults.touchPaddingCoarseDp
            )
        )
    }

    val tokens = CFTokens(
        id = id,
        displayName = metadata.name.ifBlank { id },
        layout = layoutType,
        metal = metal,
        lcars = if (layoutType == CFLayout.Lcars) LcarsTokens.lcars else null,
        metro = if (layoutType == CFLayout.Metro) MetroTokens.metro else null,
        status = when (id) {
            "e-ink" -> EInkTokens.status
            "high-contrast" -> HighContrastTokens.status
            "paper-ink" -> PaperInkTokens.status
            else -> CFStatusColors(
                completed = hexToColor(colorScheme.primary, CFStatusColors().completed),
                ongoing = hexToColor(colorScheme.secondary, CFStatusColors().ongoing),
                neutral = hexToColor(colorScheme.onSurfaceVariant, CFStatusColors().neutral)
            )
        },
        playerControls = when (id) {
            "e-ink" -> EInkTokens.playerControls
            "high-contrast" -> HighContrastTokens.playerControls
            "paper-ink" -> PaperInkTokens.playerControls
            else -> CFPlayerControls(
                playButtonContainer = scheme.primary,
                playButtonIcon = scheme.onPrimary,
                controlIcon = scheme.onSurface,
                secondaryControlContainer = scheme.primaryContainer.copy(alpha = 0.2f),
                activeTrack = scheme.primary,
                inactiveTrack = scheme.onSurface.copy(alpha = 0.25f),
                thumb = scheme.primary,
                activeAccent = scheme.primary,
                surfaceOverlay = scheme.background,
                sheetBackground = scheme.surface
            )
        },
        liveRegion = livePolicy,
        spatial = spatialTokens,
        mediaCategories = when (id) {
            "e-ink" -> EInkTokens.mediaCategories
            "high-contrast" -> HighContrastTokens.mediaCategories
            "paper-ink" -> PaperInkTokens.mediaCategories
            else -> if (isDark) CFMediaCategoryDefaults.darkPalette() else CFMediaCategoryDefaults.lightPalette()
        },
        placeholderCoverColors = listOf(
            scheme.primary,
            scheme.secondary,
            scheme.tertiary,
            scheme.primaryContainer,
            scheme.secondaryContainer,
            scheme.tertiaryContainer,
            scheme.surfaceVariant,
            scheme.inversePrimary
        )
    )

    return CFPalette(scheme = scheme, tokens = tokens)
}

object DynamicCFThemeRegistry {
    private val jsonInstance = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val staticDefaultPalettes = mapOf(
        "navy-gold" to CFThemes.NavyGold,
        "rose-gold" to CFThemes.RoseGold,
        "emerald-silver" to CFThemes.EmeraldSilver,
        "midnight-amber" to CFThemes.MidnightAmber,
        "paper-ink" to CFThemes.PaperInk,
        "neo-noir-neon" to CFThemes.NeoNoirNeon,
        "lcars" to CFThemes.Lcars,
        "metro" to CFThemes.Metro,
        "e-ink" to CFThemes.EInk,
        "high-contrast" to CFThemes.HighContrast,
    )

    private val dynamicPalettes = java.util.concurrent.ConcurrentHashMap<String, CFPalette>()

    @Volatile
    private var isInitialized = false

    private fun ensureAutoInitialized() {
        if (!isInitialized) {
            synchronized(this) {
                if (!isInitialized) {
                    loadFromClasspathResources()
                    isInitialized = true
                }
            }
        }
    }

    fun loadFromAssets(context: android.content.Context) {
        try {
            val assetManager = context.assets
            val files = assetManager.list("ktheme") ?: emptyArray()
            for (file in files) {
                if (file.endsWith(".json") && file != "tokens.json") {
                    try {
                        assetManager.open("ktheme/$file").use { inputStream ->
                            parseAndRegisterJsonStream(inputStream)
                        }
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
        isInitialized = true
    }

    fun loadFromClasspathResources() {
        val knownAssetFiles = listOf(
            "art-deco.json", "art-nouveau.json", "aurora-glass-night.json", "burgundy-rose-gold.json",
            "calm-clinical.json", "charcoal-champagne.json", "deep-purple-platinum.json", "e-ink.json",
            "emerald-silver.json", "forest-copper.json", "frutiger-aero.json", "high-contrast.json",
            "ink-terminal-modern.json", "lcars.json", "linkpoint-cobalt.json", "linkpoint-gold.json",
            "midnight-amber.json", "navy-gold.json", "neo-noir-neon.json", "obsidian-crimson.json",
            "paper-ink.json", "rose-gold.json", "royal-bronze.json", "royal-silver.json",
            "slate-cyan.json", "slate-gunmetal.json", "solarpunk-civic.json", "windows-phone-metro.json"
        )
        val classLoader = DynamicCFThemeRegistry::class.java.classLoader
        for (fileName in knownAssetFiles) {
            val resourcePaths = listOf("ktheme/$fileName", "assets/ktheme/$fileName")
            for (path in resourcePaths) {
                val stream = classLoader?.getResourceAsStream(path)
                if (stream != null) {
                    try {
                        stream.use { parseAndRegisterJsonStream(it) }
                        break
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun parseAndRegisterJsonString(jsonStr: String): CFPalette? {
        if (jsonStr.isBlank()) return null
        return try {
            val dto = jsonInstance.decodeFromString<KthemeThemeDefinitionDto>(jsonStr)
            val palette = dto.toCFPalette()
            dynamicPalettes[palette.tokens.id] = palette
            palette
        } catch (_: Exception) {
            null
        }
    }

    fun parseAndRegisterJsonStream(inputStream: java.io.InputStream): CFPalette? {
        val jsonStr = inputStream.bufferedReader().use { it.readText() }
        return parseAndRegisterJsonString(jsonStr)
    }

    val allPalettes: List<CFPalette>
        get() {
            ensureAutoInitialized()
            val result = LinkedHashMap<String, CFPalette>()
            staticDefaultPalettes.forEach { (id, palette) -> result[id] = palette }
            dynamicPalettes.forEach { (id, palette) -> result[id] = palette }
            return result.values.toList()
        }

    fun byId(id: String): CFPalette {
        ensureAutoInitialized()
        if (id.isBlank()) return staticDefaultPalettes["navy-gold"] ?: CFThemes.NavyGold

        dynamicPalettes[id]?.let { return it }
        staticDefaultPalettes[id]?.let { return it }

        dynamicPalettes.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value?.let { return it }
        staticDefaultPalettes.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value?.let { return it }

        return staticDefaultPalettes["navy-gold"] ?: CFThemes.NavyGold
    }
}

object CFThemes {
    val NavyGold       = CFPalette(WcagContrastCorrector.ensureOutlineContrast(NavyGoldScheme),       NavyGoldTokens)
    val RoseGold       = CFPalette(WcagContrastCorrector.ensureOutlineContrast(RoseGoldScheme),       RoseGoldTokens)
    val EmeraldSilver  = CFPalette(WcagContrastCorrector.ensureOutlineContrast(EmeraldSilverScheme),  EmeraldSilverTokens)
    val MidnightAmber  = CFPalette(WcagContrastCorrector.ensureOutlineContrast(MidnightAmberScheme),  MidnightAmberTokens)
    val PaperInk       = CFPalette(WcagContrastCorrector.ensureOutlineContrast(PaperInkScheme),       PaperInkTokens)
    val NeoNoirNeon    = CFPalette(WcagContrastCorrector.ensureOutlineContrast(NeoNoirScheme),        NeoNoirTokens)
    val Lcars          = CFPalette(WcagContrastCorrector.ensureOutlineContrast(LcarsScheme),          LcarsTokens)
    val Metro          = CFPalette(WcagContrastCorrector.ensureOutlineContrast(MetroScheme),          MetroTokens)
    val EInk           = CFPalette(WcagContrastCorrector.ensureOutlineContrast(EInkScheme),           EInkTokens)
    val HighContrast   = CFPalette(WcagContrastCorrector.ensureOutlineContrast(HighContrastScheme),   HighContrastTokens)

    val All: List<CFPalette> get() = DynamicCFThemeRegistry.allPalettes

    fun byId(id: String): CFPalette = DynamicCFThemeRegistry.byId(id)
}

// ─── Spacing & shape ─────────────────────────────────────────────────────
object CFSpacing {
    val xs = 4.dp;  val sm = 8.dp;  val md = 12.dp
    val lg = 16.dp; val xl = 24.dp; val xxl = 32.dp
    val lcarsGutter = 6.dp
    val metroGutter = 10.dp

    // Adaptive grid minimum item width tokens
    val quickActionMinWidth: Dp = 100.dp
    val posterMinWidth: Dp = 160.dp
    val squareCardMinWidth: Dp = 140.dp
    val dialogChipMinWidth: Dp = 120.dp
}
