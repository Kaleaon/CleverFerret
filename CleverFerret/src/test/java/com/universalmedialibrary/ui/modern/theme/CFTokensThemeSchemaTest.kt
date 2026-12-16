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
        assertTrue("Registry must load all 28 theme definitions", themes.size >= 28)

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
}
