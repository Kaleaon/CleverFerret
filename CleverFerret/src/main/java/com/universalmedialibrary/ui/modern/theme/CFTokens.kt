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
    val isLight: Boolean = false,
)

val LocalCFTokens = compositionLocalOf<CFTokens> {
    error("CFTokens not provided — wrap your composable in CFTheme")
}

// ─── Palettes (generated at build time from canonical Ktheme tokens.json) ─

val NavyGoldTokens: CFTokens get() = GeneratedKthemePalettes.NavyGoldTokens
val RoseGoldTokens: CFTokens get() = GeneratedKthemePalettes.RoseGoldTokens
val EmeraldSilverTokens: CFTokens get() = GeneratedKthemePalettes.EmeraldSilverTokens
val MidnightAmberTokens: CFTokens get() = GeneratedKthemePalettes.MidnightAmberTokens
val PaperInkTokens: CFTokens get() = GeneratedKthemePalettes.PaperInkTokens
val NeoNoirTokens: CFTokens get() = GeneratedKthemePalettes.NeoNoirNeonTokens
val LcarsTokens: CFTokens get() = GeneratedKthemePalettes.LcarsTokens
val MetroTokens: CFTokens get() = GeneratedKthemePalettes.MetroTokens
val EInkTokens: CFTokens get() = GeneratedKthemePalettes.EInkTokens
val HighContrastTokens: CFTokens get() = GeneratedKthemePalettes.HighContrastTokens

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
        if (id == "navy-gold") CFThemes.NavyGold.scheme else darkColorScheme()
    } else {
        if (id == "paper-ink") CFThemes.PaperInk.scheme else lightColorScheme()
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
        ),
        isLight = !isDark,
    )

    return CFPalette(scheme = scheme, tokens = tokens)
}

object DynamicCFThemeRegistry {
    private val jsonInstance = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val dynamicPalettes = java.util.concurrent.ConcurrentHashMap<String, CFPalette>()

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
    }

    fun loadFromClasspathResources() {
        val classLoader = DynamicCFThemeRegistry::class.java.classLoader
        for (id in GeneratedKthemePalettes.allById.keys) {
            val resourcePaths = listOf("ktheme/$id.json", "assets/ktheme/$id.json")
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

    private val generatedCorrectedAll: List<CFPalette> by lazy {
        GeneratedKthemePalettes.all.map { it.withAccessibleOutlineContrast() }
    }

    private val generatedCorrectedById: Map<String, CFPalette> by lazy {
        generatedCorrectedAll.associateBy { it.tokens.id }
    }

    val allPalettes: List<CFPalette>
        get() {
            if (dynamicPalettes.isEmpty()) {
                return generatedCorrectedAll
            }
            val result = LinkedHashMap<String, CFPalette>(generatedCorrectedById)
            dynamicPalettes.forEach { (id, palette) -> result[id] = palette }
            return result.values.toList()
        }

    fun byId(id: String): CFPalette {
        if (id.isBlank()) return CFThemes.NavyGold

        dynamicPalettes[id]?.let { return it }
        GeneratedKthemePalettes.byIdOrNull(id)?.let { return it.withAccessibleOutlineContrast() }

        dynamicPalettes.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value?.let { return it }

        return CFThemes.NavyGold
    }
}

private fun CFPalette.withAccessibleOutlineContrast(): CFPalette {
    val corrected = WcagContrastCorrector.ensureOutlineContrast(scheme)
    return if (corrected === scheme) this else copy(scheme = corrected)
}

object CFThemes {
    val NavyGold: CFPalette       get() = GeneratedKthemePalettes.NavyGold.withAccessibleOutlineContrast()
    val RoseGold: CFPalette       get() = GeneratedKthemePalettes.RoseGold.withAccessibleOutlineContrast()
    val EmeraldSilver: CFPalette  get() = GeneratedKthemePalettes.EmeraldSilver.withAccessibleOutlineContrast()
    val MidnightAmber: CFPalette  get() = GeneratedKthemePalettes.MidnightAmber.withAccessibleOutlineContrast()
    val PaperInk: CFPalette       get() = GeneratedKthemePalettes.PaperInk.withAccessibleOutlineContrast()
    val NeoNoirNeon: CFPalette    get() = GeneratedKthemePalettes.NeoNoirNeon.withAccessibleOutlineContrast()
    val Lcars: CFPalette          get() = GeneratedKthemePalettes.Lcars.withAccessibleOutlineContrast()
    val Metro: CFPalette          get() = GeneratedKthemePalettes.Metro.withAccessibleOutlineContrast()
    val EInk: CFPalette           get() = GeneratedKthemePalettes.EInk.withAccessibleOutlineContrast()
    val HighContrast: CFPalette   get() = GeneratedKthemePalettes.HighContrast.withAccessibleOutlineContrast()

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
