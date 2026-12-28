package com.universalmedialibrary.ui.modern.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.theme.CFLayout
import com.cleverferret.core.designsystem.theme.CFSpatialTokens
import com.universalmedialibrary.services.manga.source.MangaState
import com.universalmedialibrary.services.webfiction.DownloadStatus
import com.universalmedialibrary.services.webfiction.StoryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CFTokensThemeSchemaTest {

    @Test
    fun testAllThemesRegisteredInRegistry() {
        val themes = CFThemes.All
        assertTrue("Registry must expose at least 37 unified Ktheme palettes, got ${themes.size}", themes.size >= 37)

        val themeIds = themes.map { it.tokens.id }
        assertTrue(themeIds.contains("navy-gold"))
        assertTrue(themeIds.contains("rose-gold"))
        assertTrue(themeIds.contains("emerald-silver"))
        assertTrue(themeIds.contains("midnight-amber"))
        assertTrue(themeIds.contains("paper-ink"))
        assertTrue(themeIds.contains("neo-noir-neon"))
        assertTrue(themeIds.contains("lcars"))
        assertTrue(themeIds.contains("metro"))
        assertTrue(themeIds.contains("e-ink"))
        assertTrue(themeIds.contains("high-contrast"))
        assertTrue(themeIds.contains("art-deco"))
        assertTrue(themeIds.contains("art-nouveau"))
        assertTrue(themeIds.contains("frutiger-aero"))
        assertTrue(themeIds.contains("solarpunk-civic"))
        assertTrue(themeIds.contains("material-design"))
        assertTrue(themeIds.contains("material-design-dark"))
        assertTrue(themeIds.contains("metro-zune"))
        assertTrue(themeIds.contains("stargate-atlantis"))
        assertTrue(themeIds.contains("stargate-sg1"))
    }

    @Test
    fun testSevenPreviouslyDivergentPalettesMatchCanonicalKthemeHex() {
        assertEquals(Color(0xFFD4AF37), CFThemes.NavyGold.scheme.primary)
        assertEquals(Color(0xFF0A1630), CFThemes.NavyGold.scheme.background)

        assertEquals(Color(0xFFC1818B), CFThemes.RoseGold.scheme.primary)
        assertEquals(Color(0xFF3D1F2B), CFThemes.RoseGold.scheme.background)

        assertEquals(Color(0xFFC0C0C0), CFThemes.EmeraldSilver.scheme.primary)
        assertEquals(Color(0xFF0D3B2E), CFThemes.EmeraldSilver.scheme.background)

        assertEquals(Color(0xFFFFBF00), CFThemes.MidnightAmber.scheme.primary)
        assertEquals(Color(0xFF0C1824), CFThemes.MidnightAmber.scheme.background)

        assertEquals(Color(0xFFAA43FF), CFThemes.NeoNoirNeon.scheme.primary)
        assertEquals(Color(0xFF090A10), CFThemes.NeoNoirNeon.scheme.background)

        assertEquals(Color(0xFFFF9900), CFThemes.Lcars.scheme.primary)
        assertEquals(Color(0xFF000000), CFThemes.Lcars.scheme.background)

        assertEquals(Color(0xFF00AEEF), CFThemes.Metro.scheme.primary)
        assertEquals(Color(0xFF000000), CFThemes.Metro.scheme.background)
    }

    @Test
    fun testIsLightFlagMatchesCanonicalLightAndDarkPalettes() {
        val expectedLight = setOf(
            "paper-ink",
            "e-ink",
            "frutiger-aero",
            "art-nouveau",
            "calm-clinical",
            "solarpunk-civic",
            "material-design",
            "liquid-glass",
        )
        for (palette in CFThemes.All) {
            val shouldBeLight = palette.tokens.id in expectedLight
            assertEquals(
                "Palette ${palette.tokens.id} isLight flag mismatch",
                shouldBeLight,
                palette.tokens.isLight
            )
        }
    }

    @Test
    fun testUnknownThemeIdFallbackToNavyGold() {
        val fallback = CFThemes.byId("unknown-theme")
        assertEquals("navy-gold", fallback.tokens.id)
    }

    @Test
    fun testStatusColorsResolutionForStoryStatus() {
        for (palette in CFThemes.All) {
            val status = palette.tokens.status
            assertNotNull(status.forStoryStatus(StoryStatus.COMPLETED))
            assertNotNull(status.forStoryStatus(StoryStatus.ONGOING))
            assertNotNull(status.forStoryStatus(StoryStatus.HIATUS))
            assertNotNull(status.forStoryStatus(StoryStatus.CANCELLED))
            assertNotNull(status.forStoryStatus(StoryStatus.UNKNOWN))
        }
    }

    @Test
    fun testStatusColorsResolutionForDownloadStatus() {
        for (palette in CFThemes.All) {
            val status = palette.tokens.status
            assertNotNull(status.forDownloadStatus(DownloadStatus.DOWNLOADED))
            assertNotNull(status.forDownloadStatus(DownloadStatus.DOWNLOADING))
            assertNotNull(status.forDownloadStatus(DownloadStatus.OUTDATED))
            assertNotNull(status.forDownloadStatus(DownloadStatus.FAILED))
            assertNotNull(status.forDownloadStatus(DownloadStatus.NOT_DOWNLOADED))
        }
    }

    @Test
    fun testStatusColorsResolutionForMangaState() {
        for (palette in CFThemes.All) {
            val status = palette.tokens.status
            assertNotNull(status.forMangaState(MangaState.ONGOING))
            assertNotNull(status.forMangaState(MangaState.FINISHED))
            assertNotNull(status.forMangaState(MangaState.ABANDONED))
            assertNotNull(status.forMangaState(MangaState.PAUSED))
            assertNotNull(status.forMangaState(MangaState.UPCOMING))
            assertNotNull(status.forMangaState(MangaState.UNKNOWN))
        }
    }

    @Test
    fun testPlayerControlsNonUnspecified() {
        for (palette in CFThemes.All) {
            val player = palette.tokens.playerControls
            assertNotNull(player.playButtonContainer)
            assertNotNull(player.playButtonIcon)
            assertNotNull(player.controlIcon)
            assertNotNull(player.secondaryControlContainer)
            assertNotNull(player.activeTrack)
            assertNotNull(player.inactiveTrack)
            assertNotNull(player.thumb)
            assertNotNull(player.activeAccent)
            assertNotNull(player.surfaceOverlay)
            assertNotNull(player.sheetBackground)
        }
    }

    @Test
    fun testCFTokensBackwardsCompatibilityDefaults() {
        val defaultTokens = CFTokens(
            id = "test-custom",
            displayName = "Custom Test Theme",
            layout = CFLayout.COMPOSE,
            metal = CFMetal(
                shadow = Color.Black,
                base = Color.Gray,
                highlight = Color.LightGray,
                shimmer = Color.White
            )
        )
        assertNotNull(defaultTokens.status)
        assertNotNull(defaultTokens.playerControls)
        assertEquals(Color(0xFF4CAF50), defaultTokens.status.completed)
        assertEquals(Color(0xFFFFD166), defaultTokens.playerControls.playButtonContainer)
    }

    @Test
    fun testEInkTokensMonochromeContract() {
        val eInk = CFThemes.byId("e-ink").tokens
        assertEquals(Color.Black, eInk.status.completed)
        assertEquals(Color.Black, eInk.status.ongoing)
        assertEquals(Color.Black, eInk.playerControls.playButtonContainer)
        assertEquals(Color.White, eInk.playerControls.playButtonIcon)
    }

    @Test
    fun testHighContrastTokensContract() {
        val hc = CFThemes.byId("high-contrast").tokens
        assertEquals(Color(0xFF00FF00), hc.status.completed)
        assertEquals(Color(0xFF00FFFF), hc.status.ongoing)
        assertEquals(Color.Yellow, hc.playerControls.playButtonContainer)
        assertEquals(Color.Black, hc.playerControls.playButtonIcon)
    }

    @Test
    fun testCFLayoutIntegrationAndLegacyMappings() {
        val lcarsTheme = CFThemes.byId("lcars").tokens
        assertEquals(CFLayout.SWEEP, lcarsTheme.layout)
        assertEquals("Sweep Console", lcarsTheme.layout.displayName)
        assertNotNull(lcarsTheme.layout.lcarsFrame)

        val metroTheme = CFThemes.byId("metro").tokens
        assertEquals(CFLayout.TILES, metroTheme.layout)
        assertEquals("Metro Tiles", metroTheme.layout.displayName)

        val navyGoldTheme = CFThemes.byId("navy-gold").tokens
        assertEquals(CFLayout.COMPOSE, navyGoldTheme.layout)
        assertEquals(18, navyGoldTheme.layout.corners.largeDp)
        assertEquals(14, navyGoldTheme.layout.corners.panelDp)

        // Legacy ID migration map test
        assertEquals(CFLayout.COMPOSE, CFLayout.fromId("compose"))
        assertEquals(CFLayout.SWEEP, CFLayout.fromId("lcars"))
        assertEquals(CFLayout.TILES, CFLayout.fromId("metro"))
        assertEquals(CFLayout.TERMINAL, CFLayout.fromId("terminal"))
        assertEquals(CFLayout.GLASS, CFLayout.fromId("glass"))
        assertEquals(CFLayout.RULES, CFLayout.fromId("rules"))
        assertEquals(CFLayout.PRESS, CFLayout.fromId("press"))
    }

    @Test
    fun testAllThemesExposeSpatialTouchTargetDefaults() {
        for (palette in CFThemes.All) {
            assertEquals(44.dp, palette.tokens.spatial.touchTargetMinMobile)
            assertEquals(24.dp, palette.tokens.spatial.touchTargetMinDesktop)
            assertEquals(4.dp, palette.tokens.spatial.touchPaddingCompact)
            assertEquals(10.dp, palette.tokens.spatial.touchPaddingCoarse)
        }
        assertEquals(44.dp, CFSpatialTokens.Default.touchTargetMinMobile)
    }

    @Test
    fun testAllThemesAdaptSemanticStatusAndRatingColorPairs() {
        val statusPairs = listOf(
            com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.STATE_SUCCESS to
                com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.CONTENT_SUCCESS,
            com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.STATE_WARNING to
                com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.CONTENT_WARNING,
            com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.STATE_INFO to
                com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.CONTENT_INFO,
            com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.ACCENT_RATING to
                com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.SemanticRole.CONTENT_RATING,
        )

        for (palette in CFThemes.All) {
            val s = palette.scheme
            val adapted = com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.adapt(
                com.cleverferret.core.designsystem.theme.KthemeThemeAdapterV1.KthemeSnapshot(
                    id = palette.tokens.id,
                    darkMode = !palette.tokens.isLight,
                    primary = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.primary, true),
                    onPrimary = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.onPrimary, true),
                    background = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.background, true),
                    onBackground = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.onBackground, true),
                    surface = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.surface, true),
                    onSurface = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.onSurface, true),
                    surfaceVariant = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.surfaceVariant, true),
                    outline = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.outline, true),
                    error = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.error, true),
                    onError = com.cleverferret.core.designsystem.theme.WcagContrastCorrector.formatHex(s.onError, true),
                )
            )
            statusPairs.forEach { (stateRole, contentRole) ->
                val stateColor = com.cleverferret.core.designsystem.theme.WcagContrastCorrector
                    .parseHexColor(adapted.color(stateRole))
                val contentColor = com.cleverferret.core.designsystem.theme.WcagContrastCorrector
                    .parseHexColor(adapted.color(contentRole))
                assertNotNull("Missing ${stateRole.token} for ${palette.tokens.id}", stateColor)
                assertNotNull("Missing ${contentRole.token} for ${palette.tokens.id}", contentColor)
                val pairRatio = com.cleverferret.core.designsystem.theme.WcagContrastCorrector
                    .contrastRatio(contentColor!!, stateColor!!)
                assertTrue(
                    "Theme ${palette.tokens.id} ${contentRole.token} on ${stateRole.token} must be >= 4.5:1, got $pairRatio",
                    pairRatio >= 4.5f,
                )
            }
        }
    }
}
