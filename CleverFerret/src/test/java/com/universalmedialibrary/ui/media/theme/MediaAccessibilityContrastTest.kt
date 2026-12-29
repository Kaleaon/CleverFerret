package com.universalmedialibrary.ui.media.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.universalmedialibrary.ui.folderimport.ScannedFileType
import com.universalmedialibrary.ui.modern.theme.CFMediaCategoryDefaults
import com.universalmedialibrary.ui.modern.theme.CFThemes
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WCAG_AA_BODY_CONTRAST_THRESHOLD = 4.5f
private const val WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD = 3.0f
private const val LUMINANCE_MIDPOINT_THRESHOLD = 0.2f

class MediaAccessibilityContrastTest {

    @Test
    fun bodyTextContrast_meetsWcagAaThreshold() {
        val ratio = calculateContrastRatio(MediaColors.TextPrimary, MediaColors.Background)
        assertTrue(
            "Body text contrast must be >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $ratio",
            ratio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
        )
    }

    @Test
    fun largeTextContrast_meetsWcagAaThreshold() {
        val ratio = calculateContrastRatio(MediaColors.TextSecondary, MediaColors.Background)
        assertTrue(
            "Large text contrast must be >= $WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $ratio",
            ratio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD
        )
    }

    @Test
    fun interactiveAccentContrast_meetsMinimumThreshold() {
        val ratio = calculateContrastRatio(MediaColors.AccentPrimary, MediaColors.Background)
        assertTrue(
            "Interactive element contrast must be >= $WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $ratio",
            ratio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD
        )
    }

    @Test
    fun darkMediaCategories_contrastAgainstDarkBackground_meetsWcagAaThreshold() {
        val darkPalette = CFMediaCategoryDefaults.darkPalette()
        val darkBackground = CFThemes.NavyGold.scheme.background

        ScannedFileType.values().forEach { fileType ->
            val color = darkPalette.forScannedFileType(fileType)
            val ratio = calculateContrastRatio(color, darkBackground)
            assertTrue(
                "Dark category color for $fileType ($color) against background ($darkBackground) " +
                    "must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $ratio",
                ratio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )
        }
    }

    @Test
    fun lightMediaCategories_contrastAgainstLightBackground_meetsWcagAaThreshold() {
        val lightPalette = CFMediaCategoryDefaults.lightPalette()
        val lightBackground = CFThemes.PaperInk.scheme.background

        ScannedFileType.values().forEach { fileType ->
            val color = lightPalette.forScannedFileType(fileType)
            val ratio = calculateContrastRatio(color, lightBackground)
            assertTrue(
                "Light category color for $fileType ($color) against background ($lightBackground) " +
                    "must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $ratio",
                ratio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )
        }
    }

    @Test
    fun highContrastMediaCategories_contrastAgainstBackground_meetsWcagAaThreshold() {
        val highContrastPalette = CFMediaCategoryDefaults.highContrastPalette()
        val highContrastBackground = CFThemes.HighContrast.scheme.background

        ScannedFileType.values().forEach { fileType ->
            val color = highContrastPalette.forScannedFileType(fileType)
            val ratio = calculateContrastRatio(color, highContrastBackground)
            assertTrue(
                "High contrast category color for $fileType ($color) against background ($highContrastBackground) " +
                    "must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $ratio",
                ratio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )
        }
    }

    @Test
    fun allThemes_onBackgroundContrast_meetsWcagAaThreshold() {
        val palettes = CFThemes.All
        assertTrue("Expected at least 37 palettes, got ${palettes.size}", palettes.size >= 37)

        palettes.forEach { palette ->
            val id = palette.tokens.id
            val s = palette.scheme

            val onBgRatio = calculateContrastRatio(s.onBackground, s.background)
            assertTrue(
                "Theme $id onBackground must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $onBgRatio",
                onBgRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )

            val onSurfRatio = calculateContrastRatio(s.onSurface, s.surface)
            assertTrue(
                "Theme $id onSurface must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $onSurfRatio",
                onSurfRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )

            val onSurfVarRatio = calculateContrastRatio(s.onSurfaceVariant, s.surface)
            assertTrue(
                "Theme $id onSurfaceVariant on surface must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $onSurfVarRatio",
                onSurfVarRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )

            val onPriRatio = calculateContrastRatio(s.onPrimary, s.primary)
            assertTrue(
                "Theme $id onPrimary on primary must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $onPriRatio",
                onPriRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )

            val onPriCRatio = calculateContrastRatio(s.onPrimaryContainer, s.primaryContainer)
            assertTrue(
                "Theme $id onPrimaryContainer on primaryContainer must meet >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $onPriCRatio",
                onPriCRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD
            )

            val outlineBgRatio = calculateContrastRatio(s.outline, s.background)
            assertTrue(
                "Theme $id outline on background must meet >= $WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $outlineBgRatio",
                outlineBgRatio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD
            )

            val outlineSurfRatio = calculateContrastRatio(s.outline, s.surface)
            assertTrue(
                "Theme $id outline on surface must meet >= $WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $outlineSurfRatio",
                outlineSurfRatio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD
            )
        }
    }

    @Test
    fun placeholderCoverColors_contrastWithCalculatedContentColor() {
        val palettes = listOf(
            CFThemes.NavyGold,
            CFThemes.PaperInk,
            CFThemes.HighContrast
        )

        palettes.forEach { palette ->
            palette.tokens.placeholderCoverColors.forEach { bgColor ->
                val bgLuminance = bgColor.luminance()
                val contentColor = if (bgLuminance < LUMINANCE_MIDPOINT_THRESHOLD) {
                    Color.White
                } else {
                    palette.scheme.onSurface
                }
                val ratio = calculateContrastRatio(contentColor, bgColor)
                assertTrue(
                    "Theme ${palette.tokens.id} placeholder color $bgColor must have content contrast >= " +
                        "$WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $ratio",
                    ratio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD
                )
            }
        }
    }

    @Test
    fun semanticStatusAndRatingPairs_meetWcagAaAcrossKeyThemes() {
        val keyPalettes = listOf(
            CFThemes.PaperInk,
            CFThemes.NavyGold,
            CFThemes.EInk,
            CFThemes.HighContrast,
        )
        keyPalettes.forEach { cfPalette ->
            val scheme = cfPalette.scheme
            val mediaPalette = MediaColors.MediaColorPalette.fromColorScheme(scheme)
            val statusPairs = listOf(
                "success" to (mediaPalette.success to mediaPalette.onSuccess),
                "warning" to (mediaPalette.warning to mediaPalette.onWarning),
                "info" to (mediaPalette.info to mediaPalette.onInfo),
                "error" to (mediaPalette.error to mediaPalette.onError),
                "rating" to (mediaPalette.rating to mediaPalette.onRating),
            )
            statusPairs.forEach { (name, pair) ->
                val (container, content) = pair
                val textRatio = calculateContrastRatio(content, container)
                assertTrue(
                    "Theme ${cfPalette.tokens.id} $name content contrast must be >= $WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $textRatio",
                    textRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD,
                )
                val surfaceRatio = calculateContrastRatio(container, scheme.surface)
                assertTrue(
                    "Theme ${cfPalette.tokens.id} $name icon/accent contrast on surface must be >= " +
                        "$WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $surfaceRatio",
                    surfaceRatio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD,
                )
            }
        }
    }

    @Test
    fun dismissibleInfoBanner_allVariantsMeetWcagAaAcrossThemes() {
        val keyPalettes = listOf(
            CFThemes.PaperInk,
            CFThemes.NavyGold,
            CFThemes.EInk,
            CFThemes.HighContrast,
        )
        keyPalettes.forEach { palette ->
            com.universalmedialibrary.ui.components.BannerType.entries.forEach { bannerType ->
                val colors = com.universalmedialibrary.ui.components.resolveBannerColors(
                    type = bannerType,
                    colorScheme = palette.scheme,
                )
                val textRatio = calculateContrastRatio(colors.textColor, colors.containerColor)
                val iconRatio = calculateContrastRatio(colors.iconColor, colors.containerColor)
                assertTrue(
                    "Theme ${palette.tokens.id} banner $bannerType text contrast must be >= " +
                        "$WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $textRatio",
                    textRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD,
                )
                assertTrue(
                    "Theme ${palette.tokens.id} banner $bannerType icon contrast must be >= " +
                        "$WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $iconRatio",
                    iconRatio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD,
                )
            }
        }
    }

    @Test
    fun readStatusBadgesAndRatingStars_meetWcagAaAcrossLightEInkDarkAndHighContrast() {
        val keyPalettes = listOf(
            CFThemes.PaperInk,
            CFThemes.NavyGold,
            CFThemes.EInk,
            CFThemes.HighContrast,
        )
        keyPalettes.forEach { palette ->
            com.universalmedialibrary.ui.bookshelf.ReadStatus.entries.forEach { status ->
                val badge = com.universalmedialibrary.ui.bookshelf.resolveReadStatusColors(
                    status = status,
                    colorScheme = palette.scheme,
                )
                val textRatio = calculateContrastRatio(badge.content, badge.container)
                assertTrue(
                    "Theme ${palette.tokens.id} ReadStatus.$status badge text contrast must be >= " +
                        "$WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $textRatio",
                    textRatio >= WCAG_AA_BODY_CONTRAST_THRESHOLD,
                )
            }

            val starColor = com.universalmedialibrary.ui.bookshelf.resolveRatingStarColor(palette.scheme)
            val starRatio = calculateContrastRatio(starColor, palette.scheme.surface)
            assertTrue(
                "Theme ${palette.tokens.id} rating star contrast on surface must be >= " +
                    "$WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $starRatio",
                starRatio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD,
            )
        }
    }

    @Test
    fun fileBrowserIconsAndQuickAccess_meetNonTextContrastOnLightAndDarkSurfaces() {
        val keyPalettes = listOf(
            CFThemes.PaperInk,
            CFThemes.EInk,
            CFThemes.NavyGold,
            CFThemes.HighContrast,
        )
        val quickAccess = com.universalmedialibrary.ui.media.screens.defaultQuickAccessItems()
        keyPalettes.forEach { palette ->
            com.universalmedialibrary.ui.media.screens.FileType.entries.forEach { fileType ->
                val iconColor = com.universalmedialibrary.ui.media.screens.resolveFileTypeColor(
                    fileType = fileType,
                    categories = palette.tokens.mediaCategories,
                    colorScheme = palette.scheme,
                )
                val ratio = calculateContrastRatio(iconColor, palette.scheme.surface)
                assertTrue(
                    "Theme ${palette.tokens.id} FileType.$fileType icon contrast must be >= " +
                        "$WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $ratio",
                    ratio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD,
                )
            }
            quickAccess.forEach { item ->
                val iconColor = com.universalmedialibrary.ui.media.screens.resolveQuickAccessColor(
                    item = item,
                    categories = palette.tokens.mediaCategories,
                    colorScheme = palette.scheme,
                )
                val ratio = calculateContrastRatio(iconColor, palette.scheme.surface)
                assertTrue(
                    "Theme ${palette.tokens.id} quick access '${item.name}' icon contrast must be >= " +
                        "$WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD:1, got $ratio",
                    ratio >= WCAG_AA_LARGE_TEXT_CONTRAST_THRESHOLD,
                )
            }
        }
    }

    @Test
    fun ancientArchitectButtonContentColor_meetsWcagAaAcrossVariants() {
        val variants = listOf(
            com.universalmedialibrary.ui.theme.ancientBronzeColors(),
            com.universalmedialibrary.ui.theme.silverArchitectColors(),
            com.universalmedialibrary.ui.theme.obsidianTechColors(),
        )
        val schemes = listOf(CFThemes.PaperInk.scheme, CFThemes.NavyGold.scheme, CFThemes.HighContrast.scheme)
        variants.forEach { variant ->
            schemes.forEach { scheme ->
                val contentColor = com.universalmedialibrary.ui.components.resolveAncientButtonContentColor(
                    metalPrimary = variant.metal.primary,
                    colorScheme = scheme,
                )
                val ratio = calculateContrastRatio(contentColor, variant.metal.primary)
                assertTrue(
                    "AncientArchitectButton ${variant.variant} content contrast must be >= " +
                        "$WCAG_AA_BODY_CONTRAST_THRESHOLD:1, got $ratio",
                    ratio >= WCAG_AA_BODY_CONTRAST_THRESHOLD,
                )
            }
        }
    }
}
