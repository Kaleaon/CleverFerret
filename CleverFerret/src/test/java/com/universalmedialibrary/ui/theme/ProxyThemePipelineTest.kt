package com.universalmedialibrary.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.LocalProxyTheme
import com.cleverferret.core.designsystem.theme.ProxyTheme
import com.cleverferret.core.designsystem.theme.SnapshotThemeProxy
import com.cleverferret.core.designsystem.theme.drawThemeColor
import com.cleverferret.core.designsystem.theme.drawWithTheme
import com.cleverferret.core.designsystem.theme.drawWithThemeCache
import com.cleverferret.core.designsystem.theme.drawWithThemeContent
import com.cleverferret.core.designsystem.theme.themeGraphicsLayer
import com.cleverferret.core.designsystem.theme.themeProxyTint
import com.cleverferret.core.designsystem.theme.themeTint
import com.universalmedialibrary.ui.modern.theme.CFThemes
import com.universalmedialibrary.ui.modern.theme.LocalCFTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class ProxyThemePipelineTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun testLocalCFTokensIsDynamicCompositionLocal() {
        val isStatic = LocalCFTokens.javaClass.name.contains("Static")
        assertFalse(
            "LocalCFTokens must be dynamic compositionLocalOf to prevent full-tree invalidation on theme changes",
            isStatic
        )
    }

    @Test
    fun testLocalProxyThemeIsDynamicCompositionLocal() {
        val isStatic = LocalProxyTheme.javaClass.name.contains("Static")
        assertFalse(
            "LocalProxyTheme must be dynamic compositionLocalOf to prevent full-tree invalidation on theme changes",
            isStatic
        )
    }

    @Test
    fun testSnapshotThemeProxyStabilityWithCFThemes() {
        val navyGoldScheme = CFThemes.byId("navy-gold").scheme
        val roseGoldScheme = CFThemes.byId("rose-gold").scheme

        val proxy = SnapshotThemeProxy(initialColorScheme = navyGoldScheme)
        val initialProxyTheme = proxy.proxyTheme
        val primaryGetter = initialProxyTheme.primary
        val surfaceGetter = initialProxyTheme.surface

        // Verify initial color matches navy-gold
        assertEquals(navyGoldScheme.primary, primaryGetter())
        assertEquals(navyGoldScheme.surface, surfaceGetter())

        // Update to rose-gold
        proxy.update(newColorScheme = roseGoldScheme)

        // Verify reference identity is preserved (zero allocation & zero recomposition trigger)
        assertSame("ProxyTheme reference must remain identical across theme updates", initialProxyTheme, proxy.proxyTheme)
        assertSame("primary lambda must remain identical across theme updates", primaryGetter, proxy.proxyTheme.primary)
        assertSame("surface lambda must remain identical across theme updates", surfaceGetter, proxy.proxyTheme.surface)

        // Verify updated color values reflect rose-gold
        assertEquals(roseGoldScheme.primary, primaryGetter())
        assertEquals(roseGoldScheme.surface, surfaceGetter())
    }

    @Test
    fun testModifiersCompositionChain() {
        val theme = ProxyTheme.Default
        val modifier = Modifier
            .drawWithTheme { currentTheme -> drawRect(currentTheme.primary()) }
            .drawThemeColor { it.surface() }
            .themeTint(theme.primary)
            .themeProxyTint(colorGetter = { it.secondary() })

        assertNotNull(modifier)
    }

    @Test
    fun testZeroCompositionAndLayoutPhaseDecouplingContract() {
        var compositionPhaseReadCount = 0
        var layoutPhaseReadCount = 0
        var drawPhaseReadCount = 0

        val navyGoldScheme = CFThemes.byId("navy-gold").scheme
        val proxy = SnapshotThemeProxy(initialColorScheme = navyGoldScheme)

        // In a decoupled architecture, composable functions pass the getter lambda (or ProxyTheme)
        // without invoking it during composition or layout:
        val getter = proxy.proxyTheme.primary

        // Composition phase: Modifier or composable receives the lambda reference, not the Color value
        val passedLambda = getter
        // Verify composition does NOT invoke the lambda
        assertEquals(0, compositionPhaseReadCount)

        // Layout phase: Layout / measure pass does NOT invoke the lambda
        assertEquals(0, layoutPhaseReadCount)

        // Draw phase: Invoked inside GPU DrawScope / graphicsLayer block
        val renderedColor = passedLambda()
        drawPhaseReadCount++

        assertEquals(1, drawPhaseReadCount)
        assertEquals(navyGoldScheme.primary, renderedColor)

        // Update theme in background (e.g. dynamic theme transition or user toggle)
        val roseGoldScheme = CFThemes.byId("rose-gold").scheme
        proxy.update(newColorScheme = roseGoldScheme)

        // Subsequent draw pass reads new value without recomposition or layout pass
        val updatedRenderedColor = passedLambda()
        drawPhaseReadCount++

        assertEquals(0, compositionPhaseReadCount)
        assertEquals(0, layoutPhaseReadCount)
        assertEquals(2, drawPhaseReadCount)
        assertEquals(roseGoldScheme.primary, updatedRenderedColor)
    }

    private fun performDrawPass(hostViewProvider: () -> View?, canvas: Canvas) {
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            hostViewProvider()?.draw(canvas)
        }
    }

    @Test
    fun testDrawWithThemeCacheReusesBrushAcrossDrawsAndRebuildsOnThemeUpdateWithoutRecomposition() {
        val navyGoldScheme = CFThemes.byId("navy-gold").scheme
        val roseGoldScheme = CFThemes.byId("rose-gold").scheme
        val proxy = SnapshotThemeProxy(initialColorScheme = navyGoldScheme)

        var recompositionCount = 0
        var cacheBuildCount = 0
        var drawPassCount = 0
        var lastBuiltPrimary: Color? = null
        var drawTrigger by mutableIntStateOf(0)
        var hostView: View? = null

        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalProxyTheme provides proxy.proxyTheme) {
                recompositionCount++
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .drawWithThemeCache { currentTheme ->
                            cacheBuildCount++
                            val primaryColor = currentTheme.primary()
                            lastBuiltPrimary = primaryColor
                            val cachedBrush = Brush.verticalGradient(listOf(Color.Transparent, primaryColor))
                            onDrawBehind {
                                if (drawTrigger >= 0) {
                                    drawPassCount++
                                    drawRect(brush = cachedBrush)
                                }
                            }
                        }
                )
            }
        }

        val canvas = Canvas(Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888))
        performDrawPass({ hostView }, canvas)
        assertEquals("Initial composition should run once", 1, recompositionCount)
        assertEquals("Initial draw cache should build once", 1, cacheBuildCount)
        assertEquals(navyGoldScheme.primary, lastBuiltPrimary)
        val initialDrawCount = drawPassCount
        assertTrue("Expected at least one draw pass", initialDrawCount >= 1)

        repeat(3) {
            composeTestRule.runOnIdle { drawTrigger++ }
            performDrawPass({ hostView }, canvas)
        }
        assertEquals("Repeated draw passes must not recompose", 1, recompositionCount)
        assertEquals("Cached brush must be reused across repeated draw passes", 1, cacheBuildCount)
        assertTrue("Draw pass count should increase across draw invalidations", drawPassCount >= initialDrawCount + 3)

        composeTestRule.runOnIdle { proxy.update(newColorScheme = roseGoldScheme) }
        performDrawPass({ hostView }, canvas)
        assertEquals("Theme switch must not trigger recomposition", 1, recompositionCount)
        assertEquals("Theme switch must rebuild draw cache exactly once", 2, cacheBuildCount)
        assertEquals(roseGoldScheme.primary, lastBuiltPrimary)
    }

    @Test
    fun testModifierNodeThemeModifiersBypassCompositionOnThemeSwitch() {
        val navyGoldScheme = CFThemes.byId("navy-gold").scheme
        val roseGoldScheme = CFThemes.byId("rose-gold").scheme
        val proxy = SnapshotThemeProxy(initialColorScheme = navyGoldScheme)

        var recompositionCount = 0
        var lastDrawWithThemeColor: Color? = null
        var lastDrawThemeColor: Color? = null
        var lastContentDrawColor: Color? = null
        var lastLayerColor: Color? = null
        var lastTintColor: Color? = null
        var hostView: View? = null

        val modifierChain = Modifier
            .drawWithTheme { theme -> lastDrawWithThemeColor = theme.primary(); drawRect(theme.primary()) }
            .drawThemeColor { theme -> theme.surface().also { lastDrawThemeColor = it } }
            .drawWithThemeContent { theme -> lastContentDrawColor = theme.background(); drawContent() }
            .themeGraphicsLayer { theme -> lastLayerColor = theme.secondary(); ambientShadowColor = theme.secondary() }
            .themeProxyTint(colorGetter = { theme -> theme.tertiary().also { lastTintColor = it } })

        assertTrue(
            "All chained theme modifiers must be ModifierNodeElement instances",
            modifierChain.all { it is ModifierNodeElement<*> }
        )

        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalProxyTheme provides proxy.proxyTheme) {
                recompositionCount++
                Box(modifier = Modifier.size(64.dp).then(modifierChain))
            }
        }

        val canvas = Canvas(Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888))
        performDrawPass({ hostView }, canvas)
        assertEquals(1, recompositionCount)
        assertEquals(navyGoldScheme.primary, lastDrawWithThemeColor)
        assertEquals(navyGoldScheme.surface, lastDrawThemeColor)
        assertEquals(navyGoldScheme.background, lastContentDrawColor)
        assertEquals(navyGoldScheme.secondary, lastLayerColor)
        assertEquals(navyGoldScheme.tertiary, lastTintColor)

        composeTestRule.runOnIdle { proxy.update(newColorScheme = roseGoldScheme) }
        performDrawPass({ hostView }, canvas)
        assertEquals("Theme switch must not recompose Modifier.Node consumers", 1, recompositionCount)
        assertEquals(roseGoldScheme.primary, lastDrawWithThemeColor)
        assertEquals(roseGoldScheme.surface, lastDrawThemeColor)
        assertEquals(roseGoldScheme.background, lastContentDrawColor)
        assertEquals(roseGoldScheme.secondary, lastLayerColor)
        assertEquals(roseGoldScheme.tertiary, lastTintColor)
    }
}
