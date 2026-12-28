package com.cleverferret.core.designsystem.theme

import com.cleverferret.core.designsystem.tokens.DesignTokensV1
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

object KthemeThemeAdapterV1 {

    private val jsonSerializer = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Serializable
    data class LiveRegionPolicy(
        val mode: String = "polite",
        val atomic: Boolean = true,
        val relevant: String = "all",
    ) {
        fun toComposeLiveRegionMode(): androidx.compose.ui.semantics.LiveRegionMode {
            return when (mode.lowercase()) {
                "assertive" -> androidx.compose.ui.semantics.LiveRegionMode.Assertive
                "off" -> androidx.compose.ui.semantics.LiveRegionMode.Polite
                else -> androidx.compose.ui.semantics.LiveRegionMode.Polite
            }
        }
    }

    @Serializable
    data class KthemeSnapshot(
        val id: String = "custom-theme",
        val darkMode: Boolean = false,
        val primary: String? = null,
        val onPrimary: String? = null,
        val background: String? = null,
        val onBackground: String? = null,
        val surface: String? = null,
        val onSurface: String? = null,
        val surfaceVariant: String? = null,
        val outline: String? = null,
        val error: String? = null,
        val onError: String? = null,
        val liveRegion: LiveRegionPolicy = LiveRegionPolicy(),
        val spatial: CFSpatialTokens = CFSpatialTokens.Default,
        val passthroughRoles: Map<String, String> = emptyMap(),
    )

    @Serializable
    private data class KthemeMetadataDto(
        val id: String? = null
    )

    @Serializable
    private data class KthemeColorSchemeDto(
        val primary: String? = null,
        val onPrimary: String? = null,
        val background: String? = null,
        val onBackground: String? = null,
        val surface: String? = null,
        val onSurface: String? = null,
        val surfaceVariant: String? = null,
        val outline: String? = null,
        val error: String? = null,
        val onError: String? = null,
    )

    @Serializable
    private data class KthemeAccessibilityDto(
        val liveRegion: LiveRegionPolicy? = null
    )

    @Serializable
    private data class KthemeLayoutDto(
        val accessibility: KthemeAccessibilityDto? = null
    )

    @Serializable
    private data class KthemeAdaptationDto(
        val layout: KthemeLayoutDto? = null
    )

    @Serializable
    private data class KthemeSpatialTargetBoundsDto(
        val minMobile: JsonPrimitive? = null,
        val minDesktop: JsonPrimitive? = null,
        val height: JsonPrimitive? = null,
        val width: JsonPrimitive? = null,
    )

    @Serializable
    private data class KthemeSpatialPaddingDto(
        val compact: JsonPrimitive? = null,
        val coarse: JsonPrimitive? = null,
    )

    @Serializable
    private data class KthemeSpatialDto(
        val minTargetHeight: JsonPrimitive? = null,
        val minTargetWidth: JsonPrimitive? = null,
        val touchTargetMinMobile: JsonPrimitive? = null,
        val touchTargetMinDesktop: JsonPrimitive? = null,
        val touchPaddingCompact: JsonPrimitive? = null,
        val touchPaddingCoarse: JsonPrimitive? = null,
        val targetBounds: KthemeSpatialTargetBoundsDto? = null,
        val padding: KthemeSpatialPaddingDto? = null,
    )

    @Serializable
    private data class KthemeTokensDto(
        val spatial: KthemeSpatialDto? = null,
    )

    @Serializable
    private data class ThemeJsonDto(
        val id: String? = null,
        val darkMode: Boolean = false,
        val primary: String? = null,
        val onPrimary: String? = null,
        val background: String? = null,
        val onBackground: String? = null,
        val surface: String? = null,
        val onSurface: String? = null,
        val surfaceVariant: String? = null,
        val outline: String? = null,
        val error: String? = null,
        val onError: String? = null,
        val liveRegion: LiveRegionPolicy? = null,
        val passthroughRoles: Map<String, String> = emptyMap(),
        val metadata: KthemeMetadataDto? = null,
        val colorScheme: KthemeColorSchemeDto? = null,
        val adaptation: KthemeAdaptationDto? = null,
        val spatial: KthemeSpatialDto? = null,
        val tokens: KthemeTokensDto? = null,
    )

    enum class SemanticRole(val token: String) {
        ACTION_PRIMARY(DesignTokensV1.ColorRoles.ACTION_PRIMARY),
        ACTION_SECONDARY(DesignTokensV1.ColorRoles.ACTION_SECONDARY),
        CONTENT_INVERSE(DesignTokensV1.ColorRoles.CONTENT_INVERSE),
        SURFACE_BACKGROUND(DesignTokensV1.ColorRoles.SURFACE_BACKGROUND),
        CONTENT_PRIMARY(DesignTokensV1.ColorRoles.CONTENT_PRIMARY),
        SURFACE_ELEVATED(DesignTokensV1.ColorRoles.SURFACE_ELEVATED),
        SURFACE_VARIANT(DesignTokensV1.ColorRoles.SURFACE_VARIANT),
        CONTENT_SECONDARY(DesignTokensV1.ColorRoles.CONTENT_SECONDARY),
        CONTENT_TERTIARY(DesignTokensV1.ColorRoles.CONTENT_TERTIARY),
        BORDER_DEFAULT(DesignTokensV1.ColorRoles.BORDER_DEFAULT),
        STATE_ERROR(DesignTokensV1.ColorRoles.STATE_ERROR),
        CONTENT_ERROR(DesignTokensV1.ColorRoles.CONTENT_ERROR),
        STATE_SUCCESS(DesignTokensV1.ColorRoles.STATE_SUCCESS),
        CONTENT_SUCCESS(DesignTokensV1.ColorRoles.CONTENT_SUCCESS),
        STATE_WARNING(DesignTokensV1.ColorRoles.STATE_WARNING),
        CONTENT_WARNING(DesignTokensV1.ColorRoles.CONTENT_WARNING),
        STATE_INFO(DesignTokensV1.ColorRoles.STATE_INFO),
        CONTENT_INFO(DesignTokensV1.ColorRoles.CONTENT_INFO),
        ACCENT_RATING(DesignTokensV1.ColorRoles.ACCENT_RATING),
        CONTENT_RATING(DesignTokensV1.ColorRoles.CONTENT_RATING),
    }

    data class SemanticTheme(
        val id: String,
        val dark: Boolean,
        val semanticColors: Map<String, String>,
        val passthroughRoles: Map<String, String>,
        val liveRegion: LiveRegionPolicy = LiveRegionPolicy(),
        val spatial: CFSpatialTokens = CFSpatialTokens.Default,
    ) {
        fun color(role: SemanticRole): String = requireNotNull(semanticColors[role.token]) {
            "Missing semantic role ${role.token} in theme '$id'"
        }

        fun color(roleToken: String): String = requireNotNull(semanticColors[roleToken] ?: passthroughRoles[roleToken]) {
            "Missing semantic role '$roleToken' in theme '$id'"
        }
    }

    private fun resolveSpatialTokens(dto: KthemeSpatialDto?): CFSpatialTokens {
        if (dto == null) return CFSpatialTokens.Default
        val defaults = CFSpatialTokens.Default
        val minMobileRaw = (dto.touchTargetMinMobile ?: dto.targetBounds?.minMobile ?: dto.minTargetHeight)?.content
        val minDesktopRaw = (dto.touchTargetMinDesktop ?: dto.targetBounds?.minDesktop)?.content
        val compactRaw = (dto.touchPaddingCompact ?: dto.padding?.compact)?.content
        val coarseRaw = (dto.touchPaddingCoarse ?: dto.padding?.coarse)?.content
        return CFSpatialTokens(
            touchTargetMinMobileDp = DesignTokensV1.parseSpatialDp(minMobileRaw, defaults.touchTargetMinMobileDp),
            touchTargetMinDesktopDp = DesignTokensV1.parseSpatialDp(minDesktopRaw, defaults.touchTargetMinDesktopDp),
            touchPaddingCompactDp = DesignTokensV1.parseSpatialDp(compactRaw, defaults.touchPaddingCompactDp),
            touchPaddingCoarseDp = DesignTokensV1.parseSpatialDp(coarseRaw, defaults.touchPaddingCoarseDp),
        )
    }

    /**
     * Parses a Ktheme JSON snapshot string into a [KthemeSnapshot] using kotlinx.serialization.
     */
    fun parseSnapshot(jsonString: String): KthemeSnapshot {
        if (jsonString.isBlank()) return KthemeSnapshot()

        return try {
            val dto = jsonSerializer.decodeFromString<ThemeJsonDto>(jsonString)
            val themeId = dto.metadata?.id ?: dto.id ?: "custom-theme"
            val liveRegionPolicy = dto.adaptation?.layout?.accessibility?.liveRegion
                ?: dto.liveRegion
                ?: LiveRegionPolicy()
            val spatialTokens = resolveSpatialTokens(dto.spatial ?: dto.tokens?.spatial)

            KthemeSnapshot(
                id = themeId,
                darkMode = dto.darkMode,
                primary = dto.colorScheme?.primary ?: dto.primary,
                onPrimary = dto.colorScheme?.onPrimary ?: dto.onPrimary,
                background = dto.colorScheme?.background ?: dto.background,
                onBackground = dto.colorScheme?.onBackground ?: dto.onBackground,
                surface = dto.colorScheme?.surface ?: dto.surface,
                onSurface = dto.colorScheme?.onSurface ?: dto.onSurface,
                surfaceVariant = dto.colorScheme?.surfaceVariant ?: dto.surfaceVariant,
                outline = dto.colorScheme?.outline ?: dto.outline,
                error = dto.colorScheme?.error ?: dto.error,
                onError = dto.colorScheme?.onError ?: dto.onError,
                liveRegion = liveRegionPolicy,
                spatial = spatialTokens,
                passthroughRoles = dto.passthroughRoles
            )
        } catch (e: Exception) {
            KthemeSnapshot()
        }
    }

    /**
     * Adapts a [KthemeSnapshot] into a [SemanticTheme] with automatic fallback resolution.
     * Incomplete theme snapshots automatically inherit missing roles from base default themes.
     */
    fun adapt(snapshot: KthemeSnapshot): SemanticTheme {
        val base = if (snapshot.darkMode) DefaultBaseThemes.DARK_BASE else DefaultBaseThemes.LIGHT_BASE

        val primary = snapshot.primary?.takeIf { it.isNotBlank() } ?: base.primary!!
        val onPrimary = snapshot.onPrimary?.takeIf { it.isNotBlank() } ?: base.onPrimary!!
        val background = snapshot.background?.takeIf { it.isNotBlank() } ?: base.background!!
        val onBackground = snapshot.onBackground?.takeIf { it.isNotBlank() } ?: base.onBackground!!
        val surface = snapshot.surface?.takeIf { it.isNotBlank() } ?: base.surface!!
        val onSurface = snapshot.onSurface?.takeIf { it.isNotBlank() } ?: base.onSurface!!
        val surfaceVariant = snapshot.surfaceVariant?.takeIf { it.isNotBlank() }
            ?: snapshot.passthroughRoles[DesignTokensV1.ColorRoles.SURFACE_VARIANT]?.takeIf { it.isNotBlank() }
            ?: base.passthroughRoles[DesignTokensV1.ColorRoles.SURFACE_VARIANT]
        val rawOutline = snapshot.outline?.takeIf { it.isNotBlank() } ?: base.outline!!
        val outline = WcagContrastCorrector.ensureOutlineHexContrast(
            outlineHex = rawOutline,
            surfaceHex = surface,
            surfaceVariantHex = surfaceVariant,
        )
        val error = snapshot.error?.takeIf { it.isNotBlank() } ?: base.error!!
        val onError = snapshot.onError?.takeIf { it.isNotBlank() } ?: base.onError!!

        val referenceSurfaces = listOf(surface, background)
        val (stateSuccess, contentSuccess) = resolveStatusPair(
            snapshot, base, DesignTokensV1.ColorRoles.STATE_SUCCESS, DesignTokensV1.ColorRoles.CONTENT_SUCCESS, referenceSurfaces
        )
        val (stateWarning, contentWarning) = resolveStatusPair(
            snapshot, base, DesignTokensV1.ColorRoles.STATE_WARNING, DesignTokensV1.ColorRoles.CONTENT_WARNING, referenceSurfaces
        )
        val (stateInfo, contentInfo) = resolveStatusPair(
            snapshot, base, DesignTokensV1.ColorRoles.STATE_INFO, DesignTokensV1.ColorRoles.CONTENT_INFO, referenceSurfaces
        )
        val (accentRating, contentRating) = resolveStatusPair(
            snapshot, base, DesignTokensV1.ColorRoles.ACCENT_RATING, DesignTokensV1.ColorRoles.CONTENT_RATING, referenceSurfaces
        )

        val semantic = linkedMapOf(
            DesignTokensV1.ColorRoles.ACTION_PRIMARY to primary,
            DesignTokensV1.ColorRoles.CONTENT_INVERSE to onPrimary,
            DesignTokensV1.ColorRoles.SURFACE_BACKGROUND to background,
            DesignTokensV1.ColorRoles.CONTENT_PRIMARY to onBackground,
            DesignTokensV1.ColorRoles.SURFACE_ELEVATED to surface,
            DesignTokensV1.ColorRoles.CONTENT_SECONDARY to onSurface,
            DesignTokensV1.ColorRoles.BORDER_DEFAULT to outline,
            DesignTokensV1.ColorRoles.STATE_ERROR to error,
            DesignTokensV1.ColorRoles.CONTENT_ERROR to onError,
            DesignTokensV1.ColorRoles.STATE_SUCCESS to stateSuccess,
            DesignTokensV1.ColorRoles.CONTENT_SUCCESS to contentSuccess,
            DesignTokensV1.ColorRoles.STATE_WARNING to stateWarning,
            DesignTokensV1.ColorRoles.CONTENT_WARNING to contentWarning,
            DesignTokensV1.ColorRoles.STATE_INFO to stateInfo,
            DesignTokensV1.ColorRoles.CONTENT_INFO to contentInfo,
            DesignTokensV1.ColorRoles.ACCENT_RATING to accentRating,
            DesignTokensV1.ColorRoles.CONTENT_RATING to contentRating,
        )

        // Merge extra base passthrough roles if not provided in snapshot
        base.passthroughRoles.forEach { (role, defaultColor) ->
            if (!semantic.containsKey(role)) {
                semantic[role] = snapshot.passthroughRoles[role]?.takeIf { it.isNotBlank() } ?: defaultColor
            }
        }

        snapshot.passthroughRoles.forEach { (role, value) ->
            if (value.isNotBlank() && !semantic.containsKey(role)) {
                semantic[role] = value
            }
        }

        return SemanticTheme(
            id = snapshot.id,
            dark = snapshot.darkMode,
            semanticColors = semantic.toMap(),
            passthroughRoles = snapshot.passthroughRoles.toMap(),
            liveRegion = snapshot.liveRegion,
            spatial = snapshot.spatial,
        )
    }

    private fun resolveStatusPair(
        snapshot: KthemeSnapshot,
        base: KthemeSnapshot,
        stateRole: String,
        contentRole: String,
        referenceSurfaces: List<String>,
    ): Pair<String, String> {
        val rawState = resolveRoleHex(snapshot, base, stateRole)
        val stateHex = WcagContrastCorrector.ensureHexContrast(rawState, referenceSurfaces)
        val contentHex = WcagContrastCorrector.resolveAccessibleContentHex(
            containerHex = stateHex,
            preferredContentHex = resolveRoleHex(snapshot, base, contentRole),
        )
        return stateHex to contentHex
    }

    private fun resolveRoleHex(
        snapshot: KthemeSnapshot,
        base: KthemeSnapshot,
        role: String,
    ): String {
        return snapshot.passthroughRoles[role]?.takeIf { it.isNotBlank() }
            ?: base.passthroughRoles[role]!!
    }

    /**
     * Convenience method to parse JSON directly into a [SemanticTheme].
     */
    fun fromJson(jsonString: String): SemanticTheme = adapt(parseSnapshot(jsonString))
}
