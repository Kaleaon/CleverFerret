package com.universalmedialibrary.ui.reader.typography

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.Locale

private const val HTTP_OK = 200
private const val HTTP_NOT_FOUND = 404
private const val FONTS_DIR_NAME = "fonts"
private const val MIME_TTF = "font/ttf"
private const val MIME_OTF = "font/otf"
private const val MIME_PLAIN = "text/plain"
private const val CHARSET_UTF8 = "UTF-8"

/**
 * Shared WebViewClient that streams imported .ttf and .otf custom fonts from app-private
 * filesDir/fonts/ over a virtual HTTPS origin without enabling WebView file access.
 */
class CustomFontWebViewClient(
    private val fontsDir: File,
    private val fontsProvider: () -> List<CustomFontEntity>,
    private val shouldOverrideUrl: (WebView?, String?) -> Boolean = { _, _ -> false },
    private val onPageFinishedCallback: (WebView?, String?) -> Unit = { _, _ -> }
) : WebViewClient() {

    constructor(
        context: Context,
        fontsProvider: () -> List<CustomFontEntity>,
        shouldOverrideUrl: (WebView?, String?) -> Boolean = { _, _ -> false },
        onPageFinishedCallback: (WebView?, String?) -> Unit = { _, _ -> }
    ) : this(
        fontsDir = File(context.filesDir, FONTS_DIR_NAME),
        fontsProvider = fontsProvider,
        shouldOverrideUrl = shouldOverrideUrl,
        onPageFinishedCallback = onPageFinishedCallback
    )

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        return shouldOverrideUrl(view, request?.url?.toString())
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        return interceptFontRequest(request?.url)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        onPageFinishedCallback(view, url)
    }

    fun interceptFontRequest(uri: Uri?): WebResourceResponse? {
        if (uri == null || !isVirtualFontUri(uri)) {
            return null
        }

        val fontId = extractValidatedFontId(uri.encodedPath.orEmpty(), uri.path.orEmpty())
        val fontEntity = fontId?.let { id -> fontsProvider().firstOrNull { it.id == id } }
        return if (fontEntity != null) {
            streamConfinedFont(fontEntity)
        } else {
            notFoundResponse()
        }
    }

    private fun isVirtualFontUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        val path = uri.path.orEmpty()
        return scheme == "https" &&
            host == ReaderFontConstants.VIRTUAL_HOST &&
            path.startsWith(ReaderFontConstants.VIRTUAL_FONTS_PATH_PREFIX)
    }

    private fun extractValidatedFontId(rawPath: String, decodedPath: String): String? {
        val rawSegment = rawPath.removePrefix(ReaderFontConstants.VIRTUAL_FONTS_PATH_PREFIX)
        val decodedSegment = decodedPath.removePrefix(ReaderFontConstants.VIRTUAL_FONTS_PATH_PREFIX)

        val hasInvalidChars = rawSegment.isBlank() ||
            decodedSegment.isBlank() ||
            containsTraversalOrSeparator(rawSegment) ||
            containsTraversalOrSeparator(decodedSegment)
        if (hasInvalidChars) {
            return null
        }

        val lower = decodedSegment.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".${ReaderFontConstants.EXT_TTF}") -> decodedSegment.dropLast(EXTENSION_LENGTH)
            lower.endsWith(".${ReaderFontConstants.EXT_OTF}") -> decodedSegment.dropLast(EXTENSION_LENGTH)
            else -> decodedSegment
        }.takeIf { it.isNotBlank() }
    }

    private fun containsTraversalOrSeparator(segment: String): Boolean {
        val lower = segment.lowercase(Locale.ROOT)
        return lower.contains("..") ||
            lower.contains("/") ||
            lower.contains("\\") ||
            lower.contains("\u0000") ||
            lower.contains("%2e") ||
            lower.contains("%2f") ||
            lower.contains("%5c")
    }

    private fun streamConfinedFont(fontEntity: CustomFontEntity): WebResourceResponse {
        return try {
            val canonicalFontsDir = fontsDir.canonicalFile
            val canonicalTarget = File(fontEntity.filePath).canonicalFile
            val dirPrefix = canonicalFontsDir.path.trimEnd(File.separatorChar) + File.separator
            val isConfined = canonicalTarget.path.startsWith(dirPrefix)
            val mimeType = resolveFontMimeType(canonicalTarget.extension)

            val isValidFontFile = isConfined && mimeType != null && canonicalTarget.exists() && canonicalTarget.isFile
            if (!isValidFontFile) {
                notFoundResponse()
            } else {
                WebResourceResponse(
                    mimeType!!,
                    null,
                    HTTP_OK,
                    "OK",
                    mapOf(
                        "Access-Control-Allow-Origin" to "*",
                        "Cache-Control" to "public, max-age=31536000"
                    ),
                    FileInputStream(canonicalTarget)
                )
            }
        } catch (_: IOException) {
            notFoundResponse()
        } catch (_: SecurityException) {
            notFoundResponse()
        }
    }

    private fun resolveFontMimeType(extension: String): String? {
        return when (extension.lowercase(Locale.ROOT)) {
            ReaderFontConstants.EXT_TTF -> MIME_TTF
            ReaderFontConstants.EXT_OTF -> MIME_OTF
            else -> null
        }
    }

    private fun notFoundResponse(): WebResourceResponse {
        return WebResourceResponse(
            MIME_PLAIN,
            CHARSET_UTF8,
            HTTP_NOT_FOUND,
            "Not Found",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    private companion object {
        const val EXTENSION_LENGTH = 4
    }
}
