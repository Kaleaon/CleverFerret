package com.universalmedialibrary.ui.reader.typography

import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val TEST_FONT_SIZE = 20
private const val TEST_LINE_HEIGHT = 1.8f

class ReaderHtmlBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildHtml_builtInSerifFont_emitsCssWithoutFontFace() {
        val settings = ReaderSettings.fromEntity(ReaderSettings.default()).copy(
            fontFamily = ReaderFontConstants.FONT_SERIF,
            fontSize = TEST_FONT_SIZE,
            lineHeight = TEST_LINE_HEIGHT,
            theme = "Dark"
        )

        val html = ReaderHtmlBuilder.buildFromReaderSettings(
            content = "<p>Hello world</p>",
            settings = settings,
            customFonts = emptyList()
        )

        assertFalse(html.contains("@font-face"))
        assertTrue(html.contains("font-family: serif;"))
        assertTrue(html.contains("font-size: 20px;"))
        assertTrue(html.contains("line-height: 1.8;"))
        assertTrue(html.contains("background-color: #1a1a1a;"))
        assertTrue(html.contains("<p>Hello world</p>"))
    }

    @Test
    fun buildHtml_customTtfFontMatchedById_emitsValidFontFaceRule() {
        val fontFile = tempFolder.newFile("custom_bookerly.ttf").apply { writeBytes(byteArrayOf(0, 1, 0, 0)) }
        val customFont = CustomFontEntity(
            id = "bookerly-id",
            displayName = "Bookerly",
            filePath = fontFile.absolutePath
        )
        val settings = ReaderSettings.fromEntity(ReaderSettings.default()).copy(
            fontFamily = "bookerly-id"
        )

        val html = ReaderHtmlBuilder.buildFromReaderSettings(
            content = "<p>Chapter 1</p>",
            settings = settings,
            customFonts = listOf(customFont)
        )

        assertTrue(html.contains("@font-face"))
        assertTrue(html.contains("https://appassets.cleverferret.local/fonts/bookerly-id.ttf"))
        assertTrue(html.contains("format('truetype')"))
        assertTrue(html.contains("font-family: 'CleverFerretCustomFont', serif;"))
    }

    @Test
    fun buildHtml_customOtfFontMatchedByFilePath_emitsOpentypeFormatHint() {
        val fontFile = tempFolder.newFile("custom_cjk.otf").apply { writeBytes(byteArrayOf(0x4F, 0x54, 0x54, 0x4F)) }
        val customFont = CustomFontEntity(
            id = "cjk-id",
            displayName = "Noto Serif CJK",
            filePath = fontFile.absolutePath
        )
        val settings = ReaderSettings.fromEntity(ReaderSettings.default()).copy(
            fontFamily = fontFile.absolutePath
        )

        val html = ReaderHtmlBuilder.buildFromReaderSettings(
            content = "<p>Chapter 1</p>",
            settings = settings,
            customFonts = listOf(customFont)
        )

        assertTrue(html.contains("@font-face"))
        assertTrue(html.contains("https://appassets.cleverferret.local/fonts/cjk-id.otf"))
        assertTrue(html.contains("format('opentype')"))
    }

    @Test
    fun buildHtml_deletedCustomFont_fallsBackCleanlyToDefaultWithoutFontFace() {
        val missingFile = File(tempFolder.root, "deleted.ttf")
        val deletedFont = CustomFontEntity(
            id = "deleted-id",
            displayName = "Deleted",
            filePath = missingFile.absolutePath
        )
        val settings = ReaderSettings.fromEntity(ReaderSettings.default()).copy(
            fontFamily = "deleted-id"
        )

        val html = ReaderHtmlBuilder.buildFromReaderSettings(
            content = "<p>Fallback text</p>",
            settings = settings,
            customFonts = listOf(deletedFont)
        )

        assertFalse(html.contains("@font-face"))
        assertTrue(html.contains("font-family: serif;"))
    }
}
