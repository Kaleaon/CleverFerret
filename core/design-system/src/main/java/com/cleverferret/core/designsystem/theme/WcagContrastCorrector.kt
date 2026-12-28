package com.cleverferret.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin WCAG 2.2 relative luminance, contrast ratio, and lightness-only
 * contrast auto-correction utility for UI theme adapters and reader typography.
 *
 * Adjusts only HSL lightness so brand hue and saturation are preserved while
 * meeting WCAG 2.2 SC 1.4.11 (3.0:1 non-text contrast) and SC 1.4.1 / G183.
 */
object WcagContrastCorrector {

    const val MIN_NON_TEXT_CONTRAST: Float = 3.0f
    const val MIN_TEXT_CONTRAST: Float = 4.5f

    private const val SRGB_LINEAR_THRESHOLD = 0.04045
    private const val SRGB_LINEAR_DIVISOR = 12.92
    private const val SRGB_OFFSET = 0.055
    private const val SRGB_SCALE = 1.055
    private const val SRGB_GAMMA = 2.4

    private const val LUMINANCE_RED_WEIGHT = 0.2126
    private const val LUMINANCE_GREEN_WEIGHT = 0.7152
    private const val LUMINANCE_BLUE_WEIGHT = 0.0722
    private const val CONTRAST_LUMINANCE_OFFSET = 0.05f

    private const val HALF = 0.5f
    private const val SIX = 6f
    private const val FOUR = 4f
    private const val ONE_SIXTH = 1f / 6f
    private const val ONE_THIRD = 1f / 3f
    private const val TWO_THIRDS = 2f / 3f
    private const val CHANNEL_MAX_INT = 255
    private const val CHANNEL_MAX_FLOAT = 255f
    private const val BINARY_SEARCH_STEPS = 16
    private const val MAX_CACHE_ENTRIES = 512

    private const val HEX_RADIX = 16
    private const val HEX_RGB_LENGTH = 6
    private const val HEX_ARGB_LENGTH = 8
    private const val OPAQUE_ALPHA_MASK = 0xFF000000L
    private const val RGB_MASK = 0x00FFFFFF

    private val schemeCache = ConcurrentHashMap<ColorScheme, ColorScheme>()

    /**
     * Calculates WCAG 2.2 relative luminance in [0.0, 1.0] for an sRGB [Color].
     */
    fun relativeLuminance(color: Color): Float {
        val r = linearizeChannel(color.red.toDouble())
        val g = linearizeChannel(color.green.toDouble())
        val b = linearizeChannel(color.blue.toDouble())
        val luminance = LUMINANCE_RED_WEIGHT * r + LUMINANCE_GREEN_WEIGHT * g + LUMINANCE_BLUE_WEIGHT * b
        return luminance.toFloat().coerceIn(0f, 1f)
    }

    /**
     * Calculates the WCAG 2.2 contrast ratio in [1.0, 21.0] between two colors.
     */
    fun contrastRatio(foreground: Color, background: Color): Float {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + CONTRAST_LUMINANCE_OFFSET) / (darker + CONTRAST_LUMINANCE_OFFSET)
    }

    /**
     * Parses a `#RRGGBB` or `#AARRGGBB` hex color string into a Compose [Color],
     * returning `null` if the string is blank or malformed.
     */
    fun parseHexColor(hex: String?): Color? {
        if (hex.isNullOrBlank()) return null
        val clean = hex.trim().removePrefix("#")
        val parsed = clean.toLongOrNull(HEX_RADIX) ?: return null
        return when (clean.length) {
            HEX_RGB_LENGTH -> Color((parsed or OPAQUE_ALPHA_MASK).toInt())
            HEX_ARGB_LENGTH -> Color(parsed.toInt())
            else -> null
        }
    }

    /**
     * Formats a Compose [Color] as `#RRGGBB` or `#AARRGGBB`.
     */
    fun formatHex(color: Color, includeAlpha: Boolean = false): String {
        val argb = color.toArgb()
        return if (includeAlpha) {
            String.format(Locale.ROOT, "#%08X", argb)
        } else {
            String.format(Locale.ROOT, "#%06X", argb and RGB_MASK)
        }
    }

    /**
     * Ensures [scheme]'s `outline` and `outlineVariant` tokens achieve at least [minContrast]
     * against both `surface` and `surfaceVariant`, caching the resulting [ColorScheme] in memory.
     */
    fun ensureOutlineContrast(
        scheme: ColorScheme,
        minContrast: Float = MIN_NON_TEXT_CONTRAST,
    ): ColorScheme {
        if (minContrast == MIN_NON_TEXT_CONTRAST) {
            schemeCache[scheme]?.let { return it }
        }

        val referenceSurfaces = listOf(scheme.surface, scheme.surfaceVariant)
        val adjustedOutline = adjustLightnessForContrast(scheme.outline, referenceSurfaces, minContrast)
        val adjustedOutlineVariant = adjustLightnessForContrast(scheme.outlineVariant, referenceSurfaces, minContrast)

        val result = if (adjustedOutline == scheme.outline && adjustedOutlineVariant == scheme.outlineVariant) {
            scheme
        } else {
            scheme.copy(
                outline = adjustedOutline,
                outlineVariant = adjustedOutlineVariant,
            )
        }

        if (minContrast == MIN_NON_TEXT_CONTRAST) {
            if (schemeCache.size >= MAX_CACHE_ENTRIES) {
                schemeCache.clear()
            }
            schemeCache[scheme] = result
            schemeCache[result] = result
        }
        return result
    }

    /**
     * Ensures an outline hex token meets [minContrast] against [surfaceHex] and optional
     * [surfaceVariantHex]. Returns [outlineHex] verbatim when already compliant or unparseable.
     */
    fun ensureOutlineHexContrast(
        outlineHex: String,
        surfaceHex: String,
        surfaceVariantHex: String? = null,
        minContrast: Float = MIN_NON_TEXT_CONTRAST,
    ): String {
        val outlineColor = parseHexColor(outlineHex) ?: return outlineHex
        val surfaces = buildList {
            parseHexColor(surfaceHex)?.let { add(it) }
            parseHexColor(surfaceVariantHex)?.let { add(it) }
        }
        if (surfaces.isEmpty() || minContrastAgainst(outlineColor, surfaces) >= minContrast) {
            return outlineHex
        }
        val adjusted = adjustLightnessForContrast(outlineColor, surfaces, minContrast)
        val includeAlpha = outlineHex.trim().removePrefix("#").length == HEX_ARGB_LENGTH
        return formatHex(adjusted, includeAlpha = includeAlpha)
    }

    /**
     * Ensures [foregroundHex] meets [minContrast] against all non-null [backgroundHexes].
     */
    fun ensureHexContrast(
        foregroundHex: String,
        backgroundHexes: List<String?>,
        minContrast: Float = MIN_NON_TEXT_CONTRAST,
    ): String {
        val foregroundColor = parseHexColor(foregroundHex) ?: return foregroundHex
        val backgrounds = backgroundHexes.mapNotNull { parseHexColor(it) }
        if (backgrounds.isEmpty() || minContrastAgainst(foregroundColor, backgrounds) >= minContrast) {
            return foregroundHex
        }
        val adjusted = adjustLightnessForContrast(foregroundColor, backgrounds, minContrast)
        val includeAlpha = foregroundHex.trim().removePrefix("#").length == HEX_ARGB_LENGTH
        return formatHex(adjusted, includeAlpha = includeAlpha)
    }

    /**
     * Resolves a contrast-safe content color for [container], preferring [preferred] when it
     * already meets [minContrast] and otherwise choosing whichever candidate (including white/black)
     * achieves [minContrast] or highest contrast.
     */
    fun resolveAccessibleContentColor(
        container: Color,
        preferred: Color? = null,
        fallbacks: List<Color> = emptyList(),
        minContrast: Float = MIN_TEXT_CONTRAST,
    ): Color {
        if (preferred != null && contrastRatio(preferred, container) >= minContrast) {
            return preferred
        }
        val candidates = buildList {
            if (preferred != null) add(preferred)
            addAll(fallbacks)
            add(Color.White)
            add(Color.Black)
        }
        return candidates.firstOrNull { contrastRatio(it, container) >= minContrast }
            ?: candidates.maxBy { contrastRatio(it, container) }
    }

    /**
     * Hex-string variant of [resolveAccessibleContentColor] for theme snapshot adaptation.
     */
    fun resolveAccessibleContentHex(
        containerHex: String,
        preferredContentHex: String? = null,
        minContrast: Float = MIN_TEXT_CONTRAST,
    ): String {
        val container = parseHexColor(containerHex) ?: return preferredContentHex ?: "#FFFFFF"
        val preferred = parseHexColor(preferredContentHex)
        val resolved = resolveAccessibleContentColor(
            container = container,
            preferred = preferred,
            minContrast = minContrast,
        )
        val includeAlpha = preferredContentHex?.trim()?.removePrefix("#")?.length == HEX_ARGB_LENGTH
        return formatHex(resolved, includeAlpha = includeAlpha)
    }

    /**
     * Adjusts only the HSL lightness of [foreground] so its contrast ratio against every color
     * in [referenceSurfaces] is at least [minContrast], preserving original hue and saturation.
     */
    fun adjustLightnessForContrast(
        foreground: Color,
        referenceSurfaces: List<Color>,
        minContrast: Float = MIN_NON_TEXT_CONTRAST,
    ): Color {
        if (referenceSurfaces.isEmpty() || minContrastAgainst(foreground, referenceSurfaces) >= minContrast) {
            return foreground
        }

        val hsl = rgbToHsl(foreground.red, foreground.green, foreground.blue)
        val hue = hsl[0]
        val saturation = hsl[1]
        val startLightness = hsl[2]
        val alpha = foreground.alpha

        val lighterCandidate = searchUpwardLightness(hue, saturation, startLightness, alpha, referenceSurfaces, minContrast)
        val darkerCandidate = searchDownwardLightness(hue, saturation, startLightness, alpha, referenceSurfaces, minContrast)

        return selectClosestCandidate(
            startLightness = startLightness,
            lighterCandidate = lighterCandidate,
            darkerCandidate = darkerCandidate,
            hue = hue,
            saturation = saturation,
            alpha = alpha,
            referenceSurfaces = referenceSurfaces,
        )
    }

    fun clearCache() {
        schemeCache.clear()
    }

    internal fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val lightness = (max + min) * HALF
        val delta = max - min

        if (delta == 0f) {
            return floatArrayOf(0f, 0f, lightness)
        }

        val saturation = if (lightness > HALF) {
            delta / (2f - max - min)
        } else {
            delta / (max + min)
        }

        val rawHue = when (max) {
            r -> (g - b) / delta + (if (g < b) SIX else 0f)
            g -> (b - r) / delta + 2f
            else -> (r - g) / delta + FOUR
        }
        val hue = (rawHue / SIX).coerceIn(0f, 1f)

        return floatArrayOf(hue, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))
    }

    internal fun hslToColor(h: Float, s: Float, l: Float, alpha: Float = 1f): Color {
        val clampedL = l.coerceIn(0f, 1f)
        val clampedS = s.coerceIn(0f, 1f)
        val r: Float
        val g: Float
        val b: Float

        if (clampedS == 0f) {
            r = clampedL
            g = clampedL
            b = clampedL
        } else {
            val q = if (clampedL < HALF) clampedL * (1f + clampedS) else clampedL + clampedS - clampedL * clampedS
            val p = 2f * clampedL - q
            r = hueToRgb(p, q, h + ONE_THIRD)
            g = hueToRgb(p, q, h)
            b = hueToRgb(p, q, h - ONE_THIRD)
        }

        val rInt = (r * CHANNEL_MAX_FLOAT).roundToInt().coerceIn(0, CHANNEL_MAX_INT)
        val gInt = (g * CHANNEL_MAX_FLOAT).roundToInt().coerceIn(0, CHANNEL_MAX_INT)
        val bInt = (b * CHANNEL_MAX_FLOAT).roundToInt().coerceIn(0, CHANNEL_MAX_INT)
        val aInt = (alpha * CHANNEL_MAX_FLOAT).roundToInt().coerceIn(0, CHANNEL_MAX_INT)
        return Color(red = rInt, green = gInt, blue = bInt, alpha = aInt)
    }

    private fun hueToRgb(p: Float, q: Float, tInput: Float): Float {
        var t = tInput
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < ONE_SIXTH -> p + (q - p) * SIX * t
            t < HALF -> q
            t < TWO_THIRDS -> p + (q - p) * (TWO_THIRDS - t) * SIX
            else -> p
        }
    }

    private fun linearizeChannel(channel: Double): Double {
        return if (channel <= SRGB_LINEAR_THRESHOLD) {
            channel / SRGB_LINEAR_DIVISOR
        } else {
            ((channel + SRGB_OFFSET) / SRGB_SCALE).pow(SRGB_GAMMA)
        }
    }

    private fun minContrastAgainst(foreground: Color, referenceSurfaces: List<Color>): Float {
        var minimum = Float.MAX_VALUE
        for (surface in referenceSurfaces) {
            val ratio = contrastRatio(foreground, surface)
            if (ratio < minimum) {
                minimum = ratio
            }
        }
        return minimum
    }

    private fun searchUpwardLightness(
        hue: Float,
        saturation: Float,
        startLightness: Float,
        alpha: Float,
        referenceSurfaces: List<Color>,
        minContrast: Float,
    ): Pair<Float, Color>? {
        val whiteCandidate = hslToColor(hue, saturation, 1f, alpha)
        if (minContrastAgainst(whiteCandidate, referenceSurfaces) < minContrast) {
            return null
        }

        var low = startLightness
        var high = 1f
        var bestLightness = 1f
        var bestColor = whiteCandidate

        repeat(BINARY_SEARCH_STEPS) {
            val mid = (low + high) * HALF
            val candidate = hslToColor(hue, saturation, mid, alpha)
            if (minContrastAgainst(candidate, referenceSurfaces) >= minContrast) {
                bestLightness = mid
                bestColor = candidate
                high = mid
            } else {
                low = mid
            }
        }
        return bestLightness to bestColor
    }

    private fun searchDownwardLightness(
        hue: Float,
        saturation: Float,
        startLightness: Float,
        alpha: Float,
        referenceSurfaces: List<Color>,
        minContrast: Float,
    ): Pair<Float, Color>? {
        val blackCandidate = hslToColor(hue, saturation, 0f, alpha)
        if (minContrastAgainst(blackCandidate, referenceSurfaces) < minContrast) {
            return null
        }

        var low = 0f
        var high = startLightness
        var bestLightness = 0f
        var bestColor = blackCandidate

        repeat(BINARY_SEARCH_STEPS) {
            val mid = (low + high) * HALF
            val candidate = hslToColor(hue, saturation, mid, alpha)
            if (minContrastAgainst(candidate, referenceSurfaces) >= minContrast) {
                bestLightness = mid
                bestColor = candidate
                low = mid
            } else {
                high = mid
            }
        }
        return bestLightness to bestColor
    }

    private fun selectClosestCandidate(
        startLightness: Float,
        lighterCandidate: Pair<Float, Color>?,
        darkerCandidate: Pair<Float, Color>?,
        hue: Float,
        saturation: Float,
        alpha: Float,
        referenceSurfaces: List<Color>,
    ): Color {
        return when {
            lighterCandidate != null && darkerCandidate != null -> {
                val upDelta = abs(lighterCandidate.first - startLightness)
                val downDelta = abs(darkerCandidate.first - startLightness)
                if (upDelta <= downDelta) lighterCandidate.second else darkerCandidate.second
            }
            lighterCandidate != null -> lighterCandidate.second
            darkerCandidate != null -> darkerCandidate.second
            else -> {
                val whiteCandidate = hslToColor(hue, saturation, 1f, alpha)
                val blackCandidate = hslToColor(hue, saturation, 0f, alpha)
                if (minContrastAgainst(whiteCandidate, referenceSurfaces) >=
                    minContrastAgainst(blackCandidate, referenceSurfaces)
                ) {
                    whiteCandidate
                } else {
                    blackCandidate
                }
            }
        }
    }
}
