package com.universalmedialibrary.ui.modern.theme

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.CFSpatialTokens
import com.cleverferret.core.designsystem.theme.LocalSpatialTokens
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class CFThemeSpatialTokensTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun cfThemeProvidesDefaultSpatialTouchTargetTokens() {
        var resolvedMobileTarget: Dp? = null
        var resolvedDesktopTarget: Dp? = null
        var resolvedCompactPadding: Dp? = null
        var resolvedCoarsePadding: Dp? = null
        var resolvedLocalSpatial: CFSpatialTokens? = null

        composeTestRule.setContent {
            CFTheme(palette = CFThemes.NavyGold) {
                val spatial = LocalCFTokens.current.spatial
                resolvedMobileTarget = spatial.touchTargetMinMobile
                resolvedDesktopTarget = spatial.touchTargetMinDesktop
                resolvedCompactPadding = spatial.touchPaddingCompact
                resolvedCoarsePadding = spatial.touchPaddingCoarse
                resolvedLocalSpatial = LocalSpatialTokens.current
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(44.dp, resolvedMobileTarget)
        assertEquals(24.dp, resolvedDesktopTarget)
        assertEquals(4.dp, resolvedCompactPadding)
        assertEquals(10.dp, resolvedCoarsePadding)
        assertEquals(44.dp, resolvedLocalSpatial?.touchTargetMinMobile)
    }

    @Test
    fun cfThemePropagatesCustomSpatialTokensFromKthemeJson() {
        val customJson = """
            {
              "schemaVersion": 2,
              "metadata": { "id": "spatial-custom", "name": "Spatial Custom" },
              "darkMode": true,
              "colorScheme": { "primary": "#FFD166" },
              "spatial": {
                "touchTargetMinMobile": "48px",
                "touchTargetMinDesktop": "24px",
                "touchPaddingCompact": "6px",
                "touchPaddingCoarse": "12px"
              }
            }
        """.trimIndent()
        val palette = DynamicCFThemeRegistry.parseAndRegisterJsonString(customJson)!!
        var resolvedMobileTarget: Dp? = null
        var resolvedLocalMobileTarget: Dp? = null

        composeTestRule.setContent {
            CFTheme(palette = palette) {
                resolvedMobileTarget = LocalCFTokens.current.spatial.touchTargetMinMobile
                resolvedLocalMobileTarget = LocalSpatialTokens.current.touchTargetMinMobile
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(48.dp, resolvedMobileTarget)
        assertEquals(48.dp, resolvedLocalMobileTarget)
    }
}
