package com.cleverferret.core.designsystem.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.cleverferret.core.designsystem.accessibility.LiveRegionManager
import com.cleverferret.core.designsystem.accessibility.NoOpLiveRegionManager

val LocalSemanticTheme = compositionLocalOf {
    KthemeThemeAdapterV1.adapt(DefaultBaseThemes.LIGHT_BASE)
}

val LocalLiveRegionPolicy = staticCompositionLocalOf {
    KthemeThemeAdapterV1.LiveRegionPolicy()
}

val LocalLiveRegionManager = staticCompositionLocalOf<LiveRegionManager> {
    NoOpLiveRegionManager
}

val LocalSpatialTokens = staticCompositionLocalOf {
    CFSpatialTokens.Default
}

