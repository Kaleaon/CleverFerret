package com.universalmedialibrary.ui.reader

import androidx.compose.ui.text.style.TextDecoration
import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.ui.reader.components.ReaderColorScheme
import com.universalmedialibrary.ui.reader.typography.ReaderFontConstants
import com.universalmedialibrary.ui.reader.typography.ReaderHtmlBuilder
import com.universalmedialibrary.ui.reader.typography.ReaderHtmlStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN_LINK_TEXT_CONTRAST = 3.0f
private const val TEST_FONT_SIZE = 18
private const val TEST_LINE_HEIGHT = 1.5f

class ReaderLinkAccessibilityTest {

    @Test
    fun amberNight_linkToTextContrastBelowThreshold_requiresUnderline() {
        val amber = ReaderColorScheme.Amber
        val contrast = amber.linkToTextContrastRatio

        assertTrue("Amber Night link-to-text contrast is expected < 3.0:1, got $contrast", contrast < MIN_LINK_TEXT_CONTRAST)
        assertTrue("Amber Night must require underline decoration on links", amber.requiresLinkUnderline)
        assertEquals(TextDecoration.Underline, amber.linkTextDecoration)
    }

    @Test
    fun allReaderColorSchemes_meetContrastOrEnforceUnderline() {
        for (scheme in ReaderColorScheme.allSchemes()) {
            val compliantByContrast = scheme.linkToTextContrastRatio >= MIN_LINK_TEXT_CONTRAST
            val compliantByUnderline = scheme.linkTextDecoration == TextDecoration.Underline
            assertTrue(
                "Reader scheme '${scheme.name}' must either have >= 3.0:1 link-to-text contrast or underline links",
                compliantByContrast || compliantByUnderline
            )
        }
    }

    @Test
    fun readerHtmlBuilder_amberNight_emitsUnderlineDecorationOnLinks() {
        val settings = ReaderSettings.fromEntity(ReaderSettings.default()).copy(
            fontFamily = ReaderFontConstants.FONT_SERIF,
            fontSize = TEST_FONT_SIZE,
            lineHeight = TEST_LINE_HEIGHT
        )

        val html = ReaderHtmlBuilder.buildFromReaderColorScheme(
            content = "<p>Body text with a <a href=\"#fn1\">footnote link</a>.</p>",
            scheme = ReaderColorScheme.Amber,
            settings = settings
        )

        assertTrue("Amber Night HTML must declare link color", html.contains("color: #FFB74D;"))
        assertTrue("Amber Night HTML must enforce text-decoration: underline on links", html.contains("text-decoration: underline;"))
    }

    @Test
    fun readerHtmlBuilder_eInkMode_emitsUnderlineDecorationOnLinks() {
        val settings = ReaderSettings.fromEntity(ReaderSettings.default()).copy(
            fontFamily = ReaderFontConstants.FONT_SERIF,
            fontSize = TEST_FONT_SIZE,
            lineHeight = TEST_LINE_HEIGHT,
            theme = "e-ink"
        )

        val html = ReaderHtmlBuilder.buildFromReaderSettings(
            content = "<p>E-Ink text with a <a href=\"#fn2\">link</a>.</p>",
            settings = settings,
            customFonts = emptyList()
        )

        assertTrue("E-Ink HTML must use black links", html.contains("color: #000000;"))
        assertTrue("E-Ink HTML must enforce text-decoration: underline on links", html.contains("text-decoration: underline;"))
    }

    @Test
    fun readerHtmlBuilder_highLinkToTextContrast_doesNotForceUnderlineUnlessRequested() {
        val style = ReaderHtmlStyle(
            fontKey = ReaderFontConstants.FONT_SERIF,
            fontSizePx = TEST_FONT_SIZE,
            lineHeight = TEST_LINE_HEIGHT,
            backgroundColorHex = "#FFFFFF",
            textColorHex = "#000000",
            linkColorHex = "#0066CC"
        )
        val ratio = WcagContrastCorrector.contrastRatio(
            WcagContrastCorrector.parseHexColor("#0066CC")!!,
            WcagContrastCorrector.parseHexColor("#000000")!!
        )
        assertTrue("Expected >= 3.0:1 contrast between #0066CC and #000000, got $ratio", ratio >= MIN_LINK_TEXT_CONTRAST)

        val htmlWithoutForce = ReaderHtmlBuilder.buildHtml(
            content = "<p><a href=\"#a\">Link</a></p>",
            style = style,
            customFonts = emptyList()
        )
        assertFalse(
            "High-contrast links should not be forced underlined when forceLinkUnderline is false",
            htmlWithoutForce.contains("text-decoration: underline;")
        )

        val htmlWithForce = ReaderHtmlBuilder.buildHtml(
            content = "<p><a href=\"#a\">Link</a></p>",
            style = style.copy(forceLinkUnderline = true),
            customFonts = emptyList()
        )
        assertTrue(
            "forceLinkUnderline=true must always emit text-decoration: underline;",
            htmlWithForce.contains("text-decoration: underline;")
        )
    }

    @Test
    fun eInkColorScheme_explicitlyUnderlinesLinksToDifferentiateFromBlackText() {
        val linkToTextRatio = WcagContrastCorrector.contrastRatio(EInkColorScheme.Link, EInkColorScheme.Text)
        assertTrue("E-Ink link and text are both black (1:1 contrast)", linkToTextRatio < MIN_LINK_TEXT_CONTRAST)
        assertEquals(TextDecoration.Underline, EInkColorScheme.LinkTextDecoration)
        assertEquals(TextDecoration.Underline, EInkColorScheme.linkSpanStyle().textDecoration)
        assertEquals(EInkColorScheme.Link, EInkColorScheme.linkSpanStyle().color)
    }
}
