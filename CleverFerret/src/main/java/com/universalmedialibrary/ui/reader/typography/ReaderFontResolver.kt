package com.universalmedialibrary.ui.reader.typography

import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.ui.text.font.FontFamily
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import java.io.File
import java.util.Locale

object ReaderFontConstants {
    const val VIRTUAL_HOST = "appassets.cleverferret.local"
    const val VIRTUAL_BASE_URL = "https://$VIRTUAL_HOST/"
    const val VIRTUAL_FONTS_PATH_PREFIX = "/fonts/"
    const val VIRTUAL_FONTS_BASE_URL = "https://$VIRTUAL_HOST$VIRTUAL_FONTS_PATH_PREFIX"
    const val CUSTOM_FONT_CSS_FAMILY = "CleverFerretCustomFont"

    const val FONT_DEFAULT = "DEFAULT"
    const val FONT_SERIF = "SERIF"
    const val FONT_SANS_SERIF = "SANS_SERIF"
    const val FONT_MONOSPACE = "MONOSPACE"

    const val EXT_TTF = "ttf"
    const val EXT_OTF = "otf"

    val builtInOptions: List<BuiltInFontOption> = listOf(
        BuiltInFontOption(
            key = FONT_DEFAULT,
            displayName = "System Default",
            cssFontFamily = "sans-serif",
            composeFontFamily = FontFamily.Default
        ),
        BuiltInFontOption(
            key = FONT_SERIF,
            displayName = "Serif",
            cssFontFamily = "serif",
            composeFontFamily = FontFamily.Serif
        ),
        BuiltInFontOption(
            key = FONT_SANS_SERIF,
            displayName = "Sans-Serif",
            cssFontFamily = "sans-serif",
            composeFontFamily = FontFamily.SansSerif
        ),
        BuiltInFontOption(
            key = FONT_MONOSPACE,
            displayName = "Monospace",
            cssFontFamily = "monospace",
            composeFontFamily = FontFamily.Monospace
        )
    )
}

data class BuiltInFontOption(
    val key: String,
    val displayName: String,
    val cssFontFamily: String,
    val composeFontFamily: FontFamily
)

sealed interface ResolvedReaderFont {
    val key: String
    val displayName: String

    data class BuiltIn(
        override val key: String,
        override val displayName: String,
        val cssFontFamily: String,
        val composeFontFamily: FontFamily
    ) : ResolvedReaderFont

    data class Custom(
        val entity: CustomFontEntity,
        val extension: String,
        val virtualFontUrl: String,
        val formatHint: String,
        val cssFontFamilyName: String = ReaderFontConstants.CUSTOM_FONT_CSS_FAMILY
    ) : ResolvedReaderFont {
        override val key: String = entity.id
        override val displayName: String = entity.displayName
    }
}

object ReaderFontResolver {

    fun resolve(
        fontKey: String?,
        customFonts: List<CustomFontEntity>,
        defaultKey: String = ReaderFontConstants.FONT_SERIF
    ): ResolvedReaderFont {
        val trimmed = fontKey?.trim().orEmpty()
        val builtIn = matchBuiltIn(trimmed)
        if (builtIn != null) {
            return builtIn
        }

        val custom = matchCustomFont(trimmed, customFonts)
        if (custom != null) {
            return custom
        }

        return matchBuiltIn(defaultKey) ?: defaultBuiltInFont()
    }

    fun isFontSelected(selectedKey: String?, candidateKey: String, customFont: CustomFontEntity? = null): Boolean {
        val normalizedSelected = selectedKey?.trim().orEmpty()
        if (customFont != null) {
            return normalizedSelected == customFont.id ||
                normalizedSelected == customFont.filePath ||
                normalizedSelected == customFont.displayName
        }
        val selectedBuiltIn = matchBuiltIn(normalizedSelected)
        val candidateBuiltIn = matchBuiltIn(candidateKey)
        return selectedBuiltIn != null && candidateBuiltIn != null && selectedBuiltIn.key == candidateBuiltIn.key
    }

    private fun matchBuiltIn(rawKey: String): ResolvedReaderFont.BuiltIn? {
        val normalized = rawKey.lowercase(Locale.ROOT)
        val targetKey = when (normalized) {
            "serif", "georgia", "times" -> ReaderFontConstants.FONT_SERIF
            "sans_serif", "sans-serif", "sans", "roboto" -> ReaderFontConstants.FONT_SANS_SERIF
            "monospace", "mono" -> ReaderFontConstants.FONT_MONOSPACE
            "default", "system", "system default" -> ReaderFontConstants.FONT_DEFAULT
            else -> null
        }
        val option = targetKey?.let { key ->
            ReaderFontConstants.builtInOptions.firstOrNull { it.key == key }
        } ?: return null

        return ResolvedReaderFont.BuiltIn(
            key = option.key,
            displayName = option.displayName,
            cssFontFamily = option.cssFontFamily,
            composeFontFamily = option.composeFontFamily
        )
    }

    private fun matchCustomFont(
        rawKey: String,
        customFonts: List<CustomFontEntity>
    ): ResolvedReaderFont.Custom? {
        val entity = rawKey.takeIf { it.isNotEmpty() }?.let { key ->
            customFonts.firstOrNull { font ->
                font.id == key || font.filePath == key || font.displayName == key
            }
        }
        val file = entity?.let { File(it.filePath) }?.takeIf { it.exists() && it.isFile }
        val ext = file?.extension?.lowercase(Locale.ROOT)
        val formatHint = when (ext) {
            ReaderFontConstants.EXT_TTF -> "truetype"
            ReaderFontConstants.EXT_OTF -> "opentype"
            else -> null
        }
        return if (entity != null && ext != null && formatHint != null) {
            ResolvedReaderFont.Custom(
                entity = entity,
                extension = ext,
                virtualFontUrl = "${ReaderFontConstants.VIRTUAL_FONTS_BASE_URL}${entity.id}.$ext",
                formatHint = formatHint
            )
        } else {
            null
        }
    }

    private fun defaultBuiltInFont(): ResolvedReaderFont.BuiltIn {
        val serif = ReaderFontConstants.builtInOptions[1]
        return ResolvedReaderFont.BuiltIn(
            key = serif.key,
            displayName = serif.displayName,
            cssFontFamily = serif.cssFontFamily,
            composeFontFamily = serif.composeFontFamily
        )
    }
}

private const val MAX_CACHED_TYPEFACES = 16

object ReaderTypefaceCache {
    private val cache = object : LruCache<String, Typeface>(MAX_CACHED_TYPEFACES) {}

    fun resolveComposeFontFamily(
        fontKey: String?,
        customFonts: List<CustomFontEntity>,
        defaultKey: String = ReaderFontConstants.FONT_SERIF
    ): FontFamily {
        val resolved = ReaderFontResolver.resolve(
            fontKey = fontKey,
            customFonts = customFonts,
            defaultKey = defaultKey
        )
        return resolveComposeFontFamily(resolved)
    }

    fun resolveComposeFontFamily(
        resolvedFont: ResolvedReaderFont,
        fallback: FontFamily = FontFamily.Serif
    ): FontFamily {
        return when (resolvedFont) {
            is ResolvedReaderFont.BuiltIn -> resolvedFont.composeFontFamily
            is ResolvedReaderFont.Custom -> loadCachedComposeFontFamily(resolvedFont.entity.filePath, fallback)
        }
    }

    private fun loadCachedComposeFontFamily(filePath: String, fallback: FontFamily): FontFamily {
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            return fallback
        }

        val cacheKey = "${file.absolutePath}:${file.lastModified()}"
        val cached = cache.get(cacheKey)
        if (cached != null) {
            return FontFamily(cached)
        }

        return try {
            val typeface = Typeface.createFromFile(file)
            if (typeface != null) {
                cache.put(cacheKey, typeface)
                FontFamily(typeface)
            } else {
                fallback
            }
        } catch (_: Exception) {
            fallback
        }
    }

    fun clear() {
        cache.evictAll()
    }
}
