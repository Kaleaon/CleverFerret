// CFTheme — the single composable every modernized screen must be wrapped in.
// Provides Material3 ColorScheme + CFTokens + Typography in one shot.

package com.universalmedialibrary.ui.modern.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.cleverferret.core.designsystem.accessibility.rememberLiveRegionManager
import com.cleverferret.core.designsystem.accessibility.resolveContrastSafeFocusColor
import com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1
import com.cleverferret.core.designsystem.theme.LocalLiveRegionManager
import com.cleverferret.core.designsystem.theme.LocalLiveRegionPolicy
import com.cleverferret.core.designsystem.theme.LocalProxyTheme
import com.cleverferret.core.designsystem.theme.LocalSemanticTheme
import com.cleverferret.core.designsystem.theme.LocalSpatialTokens
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.cleverferret.core.designsystem.theme.rememberSnapshotThemeProxy
import com.universalmedialibrary.ui.theme.rememberFocusHighlightIndication

internal fun cfTypography(family: FontFamily = FontFamily.Default): Typography = Typography(
    displayLarge   = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold,     fontSize = 44.sp, lineHeight = 52.sp, letterSpacing = (-1.0).sp),
    displayMedium  = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold,     fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-0.6).sp),
    headlineLarge  = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold,     fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold,     fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp),
    titleLarge     = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold,     fontSize = 17.sp, lineHeight = 24.sp),
    titleMedium    = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    titleSmall     = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
    bodyLarge      = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal,   fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium     = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal,   fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall      = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal,   fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge     = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.2.sp),
    labelMedium    = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 1.4.sp),
    labelSmall     = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold,     fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 1.6.sp),
)

@Composable
fun CFTheme(
    palette: CFPalette = CFThemes.NavyGold,
    content: @Composable () -> Unit,
) {
    val correctedScheme = remember(palette.scheme) {
        WcagContrastCorrector.ensureOutlineContrast(palette.scheme)
    }

    val semanticTheme = remember(palette.tokens, correctedScheme) {
        val kthemeSnapshot = KthemeThemeAdapterV1.KthemeSnapshot(
            id = palette.tokens.id,
            darkMode = !palette.tokens.isLight,
            primary = WcagContrastCorrector.formatHex(correctedScheme.primary, includeAlpha = true),
            onPrimary = WcagContrastCorrector.formatHex(correctedScheme.onPrimary, includeAlpha = true),
            background = WcagContrastCorrector.formatHex(correctedScheme.background, includeAlpha = true),
            onBackground = WcagContrastCorrector.formatHex(correctedScheme.onBackground, includeAlpha = true),
            surface = WcagContrastCorrector.formatHex(correctedScheme.surface, includeAlpha = true),
            onSurface = WcagContrastCorrector.formatHex(correctedScheme.onSurface, includeAlpha = true),
            surfaceVariant = WcagContrastCorrector.formatHex(correctedScheme.surfaceVariant, includeAlpha = true),
            outline = WcagContrastCorrector.formatHex(correctedScheme.outline, includeAlpha = true),
            error = WcagContrastCorrector.formatHex(correctedScheme.error, includeAlpha = true),
            onError = WcagContrastCorrector.formatHex(correctedScheme.onError, includeAlpha = true),
            liveRegion = palette.tokens.liveRegion,
            spatial = palette.tokens.spatial
        )
        KthemeThemeAdapterV1.adapt(kthemeSnapshot)
    }

    val focusRingColor = remember(correctedScheme.primary, correctedScheme.surface, correctedScheme.onSurface) {
        resolveContrastSafeFocusColor(
            preferredColor = correctedScheme.primary,
            surfaceColor = correctedScheme.surface,
            fallbackColor = correctedScheme.onSurface,
        )
    }
    val focusIndication = rememberFocusHighlightIndication(focusColor = focusRingColor)
    val liveRegionManager = rememberLiveRegionManager()
    val snapshotProxy = rememberSnapshotThemeProxy(
        colorScheme = correctedScheme,
        semanticTheme = semanticTheme
    )

    val shapes = remember(palette.tokens.layout.corners) {
        palette.tokens.layout.corners.toMaterial3Shapes()
    }
    val typography = remember(palette.tokens.typography) {
        cfTypography(palette.tokens.typography)
    }

    CompositionLocalProvider(
        LocalProxyTheme provides snapshotProxy.proxyTheme,
        LocalCFTokens provides palette.tokens,
        LocalSemanticTheme provides semanticTheme,
        LocalSpatialTokens provides semanticTheme.spatial,
        LocalLiveRegionPolicy provides semanticTheme.liveRegion,
        LocalLiveRegionManager provides liveRegionManager,
    ) {
        MaterialTheme(
            colorScheme = correctedScheme,
            shapes = shapes,
            typography = typography,
        ) {
            CompositionLocalProvider(
                LocalIndication provides focusIndication,
                content = content,
            )
        }
    }
}
