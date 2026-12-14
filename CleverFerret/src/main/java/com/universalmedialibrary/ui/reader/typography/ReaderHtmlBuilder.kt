package com.universalmedialibrary.ui.reader.typography

import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
import java.util.Locale

data class ReaderHtmlStyle(
    val fontKey: String,
    val fontSizePx: Int,
    val lineHeight: Float,
    val backgroundColorHex: String,
    val textColorHex: String,
    val linkColorHex: String = "#4a90e2",
    val marginVerticalPx: Int = 20,
    val marginHorizontalPx: Int = 20,
    val textAlignCss: String = "justify",
    val defaultFontKey: String = ReaderFontConstants.FONT_SERIF
)

object ReaderHtmlBuilder {

    const val BASE_URL: String = ReaderFontConstants.VIRTUAL_BASE_URL

    fun buildFromReaderSettings(
        content: String,
        settings: ReaderSettings,
        customFonts: List<CustomFontEntity>
    ): String {
        val (bgHex, textHex) = resolveThemeHexColors(settings.theme)
        val style = ReaderHtmlStyle(
            fontKey = settings.fontFamily,
            fontSizePx = settings.fontSize,
            lineHeight = settings.lineHeight,
            backgroundColorHex = bgHex,
            textColorHex = textHex,
            marginVerticalPx = settings.marginTop,
            marginHorizontalPx = settings.marginLeft,
            textAlignCss = resolveTextAlignCss(settings.textAlignment),
            defaultFontKey = ReaderFontConstants.FONT_SERIF
        )
        return buildHtml(content = content, style = style, customFonts = customFonts)
    }

    fun buildHtml(
        content: String,
        style: ReaderHtmlStyle,
        customFonts: List<CustomFontEntity>
    ): String {
        val resolvedFont = ReaderFontResolver.resolve(
            fontKey = style.fontKey,
            customFonts = customFonts,
            defaultKey = style.defaultFontKey
        )

        val fontFaceRule = when (resolvedFont) {
            is ResolvedReaderFont.Custom -> buildFontFaceCss(resolvedFont)
            is ResolvedReaderFont.BuiltIn -> ""
        }

        val cssFontFamily = when (resolvedFont) {
            is ResolvedReaderFont.Custom -> "'${resolvedFont.cssFontFamilyName}', serif"
            is ResolvedReaderFont.BuiltIn -> resolvedFont.cssFontFamily
        }

        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <style>
                    $fontFaceRule
                    body {
                        font-family: $cssFontFamily;
                        font-size: ${style.fontSizePx}px;
                        line-height: ${style.lineHeight};
                        background-color: ${style.backgroundColorHex};
                        color: ${style.textColorHex};
                        padding: ${style.marginVerticalPx}px ${style.marginHorizontalPx}px;
                        margin: 0;
                        text-align: ${style.textAlignCss};
                    }
                    p {
                        margin: 0 0 1em 0;
                    }
                    h1, h2, h3, h4, h5, h6 {
                        margin: 1em 0 0.5em 0;
                        font-weight: bold;
                    }
                    img {
                        max-width: 100%;
                        height: auto;
                    }
                    a {
                        color: ${style.linkColorHex};
                    }
                </style>
            </head>
            <body>
                $content
            </body>
            </html>
        """.trimIndent()
    }

    private fun buildFontFaceCss(font: ResolvedReaderFont.Custom): String {
        return """
            @font-face {
                font-family: '${font.cssFontFamilyName}';
                src: url('${font.virtualFontUrl}') format('${font.formatHint}');
                font-weight: normal;
                font-style: normal;
                font-display: swap;
            }
        """.trimIndent()
    }

    fun resolveThemeHexColors(theme: String): Pair<String, String> {
        return when (theme.trim().lowercase(Locale.ROOT)) {
            "dark" -> "#1a1a1a" to "#e0e0e0"
            "black", "night" -> "#000000" to "#cccccc"
            "sepia" -> "#f4ecd8" to "#5c4b37"
            else -> "#ffffff" to "#000000"
        }
    }

    private fun resolveTextAlignCss(alignment: String): String {
        return when (alignment.trim().lowercase(Locale.ROOT)) {
            "center" -> "center"
            "right" -> "right"
            "justify" -> "justify"
            else -> "left"
        }
    }
}
