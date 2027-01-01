package com.universalmedialibrary.ui.reader.typography

import com.cleverferret.core.designsystem.theme.WcagContrastCorrector
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import com.universalmedialibrary.data.local.entity.ReaderSettings
import com.universalmedialibrary.ui.reader.components.ReaderColorScheme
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
    val defaultFontKey: String = ReaderFontConstants.FONT_SERIF,
    val forceLinkUnderline: Boolean = false
)

object ReaderHtmlBuilder {

    const val BASE_URL: String = ReaderFontConstants.VIRTUAL_BASE_URL

    fun buildFromReaderSettings(
        content: String,
        settings: ReaderSettings,
        customFonts: List<CustomFontEntity>
    ): String {
        val (bgHex, textHex) = resolveThemeHexColors(settings.theme)
        val normalizedTheme = settings.theme.trim().lowercase(Locale.ROOT)
        val isEInk = normalizedTheme == "e-ink" || normalizedTheme == "eink"
        val linkHex = when {
            isEInk -> "#000000"
            normalizedTheme == "amber" || normalizedTheme == "amber night" -> "#FFB74D"
            else -> "#4a90e2"
        }
        val style = ReaderHtmlStyle(
            fontKey = settings.fontFamily,
            fontSizePx = settings.fontSize,
            lineHeight = settings.lineHeight,
            backgroundColorHex = bgHex,
            textColorHex = textHex,
            linkColorHex = linkHex,
            marginVerticalPx = settings.marginTop,
            marginHorizontalPx = settings.marginLeft,
            textAlignCss = resolveTextAlignCss(settings.textAlignment),
            defaultFontKey = ReaderFontConstants.FONT_SERIF,
            forceLinkUnderline = isEInk
        )
        return buildHtml(content = content, style = style, customFonts = customFonts)
    }

    fun buildFromReaderColorScheme(
        content: String,
        scheme: ReaderColorScheme,
        settings: ReaderSettings,
        customFonts: List<CustomFontEntity> = emptyList(),
        forceLinkUnderline: Boolean = false
    ): String {
        val style = ReaderHtmlStyle(
            fontKey = settings.fontFamily,
            fontSizePx = settings.fontSize,
            lineHeight = settings.lineHeight,
            backgroundColorHex = WcagContrastCorrector.formatHex(scheme.backgroundColor),
            textColorHex = WcagContrastCorrector.formatHex(scheme.textColor),
            linkColorHex = WcagContrastCorrector.formatHex(scheme.linkColor),
            marginVerticalPx = settings.marginTop,
            marginHorizontalPx = settings.marginLeft,
            textAlignCss = resolveTextAlignCss(settings.textAlignment),
            defaultFontKey = ReaderFontConstants.FONT_SERIF,
            forceLinkUnderline = forceLinkUnderline || scheme.requiresLinkUnderline
        )
        return buildHtml(content = content, style = style, customFonts = customFonts)
    }

    /**
     * Returns `true` when links must render an explicit underline per WCAG 2.2 SC 1.4.1 / G183
     * because link-to-text contrast is below 3.0:1 or [forceUnderline] is requested.
     */
    fun shouldUnderlineLinks(
        textColorHex: String,
        linkColorHex: String,
        forceUnderline: Boolean = false
    ): Boolean {
        val textColor = WcagContrastCorrector.parseHexColor(textColorHex)
        val linkColor = WcagContrastCorrector.parseHexColor(linkColorHex)
        return forceUnderline ||
            textColor == null ||
            linkColor == null ||
            WcagContrastCorrector.contrastRatio(linkColor, textColor) < WcagContrastCorrector.MIN_NON_TEXT_CONTRAST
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
        val linkDecorationRule = buildLinkDecorationCss(style)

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
                    p { margin: 0 0 1em 0; }
                    h1, h2, h3, h4, h5, h6 { margin: 1em 0 0.5em 0; font-weight: bold; }
                    img { max-width: 100%; height: auto; }
                    a {
                        color: ${style.linkColorHex};$linkDecorationRule
                    }
                </style>
            </head>
            <body>
                $content
            </body>
            </html>
        """.trimIndent()
    }

    private fun buildLinkDecorationCss(style: ReaderHtmlStyle): String {
        val underline = shouldUnderlineLinks(
            textColorHex = style.textColorHex,
            linkColorHex = style.linkColorHex,
            forceUnderline = style.forceLinkUnderline
        )
        return if (underline) "\n                        text-decoration: underline;" else ""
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
            "amber", "amber night" -> "#1a0f00" to "#ffe082"
            "e-ink", "eink" -> "#ffffff" to "#000000"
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
