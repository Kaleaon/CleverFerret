package com.universalmedialibrary.ui.reader.typography

import android.webkit.WebView
import kotlin.math.roundToInt

private const val MAX_RESTORE_ATTEMPTS = 5
private const val RESTORE_RETRY_DELAY_MS = 50L

/**
 * Shared native WebView scroll capture and restoration helper that operates strictly without
 * JavaScript (keeping `javaScriptEnabled = false`).
 *
 * Uses normalized scroll ratios (`0.0f..1.0f`) relative to scrollable content height so reading
 * position remains accurate across font-size, margin, and orientation changes.
 */
object WebViewScrollPositionHelper {

    fun computeScrollableRange(
        contentHeightCssPx: Int,
        scale: Float,
        viewportHeightPx: Int
    ): Int {
        if (contentHeightCssPx <= 0 || scale <= 0f || viewportHeightPx <= 0) {
            return 0
        }
        val contentHeightPx = (contentHeightCssPx * scale).roundToInt()
        return (contentHeightPx - viewportHeightPx).coerceAtLeast(0)
    }

    fun calculateScrollRatio(scrollY: Int, scrollableRange: Int): Float {
        if (scrollableRange <= 0) return 0f
        return (scrollY.toFloat() / scrollableRange.toFloat()).coerceIn(0f, 1f)
    }

    fun calculateTargetScrollY(scrollRatio: Float, scrollableRange: Int): Int {
        if (scrollableRange <= 0) return 0
        val clamped = scrollRatio.coerceIn(0f, 1f)
        return (clamped * scrollableRange.toFloat()).roundToInt().coerceIn(0, scrollableRange)
    }

    fun attachScrollListener(
        webView: WebView,
        isRestoring: () -> Boolean,
        onScrollRatioChanged: (Float) -> Unit
    ) {
        webView.setOnScrollChangeListener { view, _, scrollY, _, _ ->
            if (isRestoring()) return@setOnScrollChangeListener
            val targetWebView = view as? WebView ?: return@setOnScrollChangeListener
            @Suppress("DEPRECATION")
            val scrollableRange = computeScrollableRange(
                contentHeightCssPx = targetWebView.contentHeight,
                scale = targetWebView.scale,
                viewportHeightPx = targetWebView.height
            )
            if (scrollableRange > 0) {
                onScrollRatioChanged(calculateScrollRatio(scrollY, scrollableRange))
            }
        }
    }

    fun restoreScrollRatio(
        webView: WebView,
        targetRatio: Float,
        onRestoreStarted: () -> Unit = {},
        onRestoreFinished: () -> Unit = {}
    ) {
        val clamped = targetRatio.coerceIn(0f, 1f)
        onRestoreStarted()
        if (clamped <= 0f) {
            webView.post {
                webView.scrollTo(0, 0)
                onRestoreFinished()
            }
            return
        }
        attemptRestore(
            webView = webView,
            targetRatio = clamped,
            attempt = 0,
            onRestoreFinished = onRestoreFinished
        )
    }

    private fun attemptRestore(
        webView: WebView,
        targetRatio: Float,
        attempt: Int,
        onRestoreFinished: () -> Unit
    ) {
        webView.post {
            @Suppress("DEPRECATION")
            val scrollableRange = computeScrollableRange(
                contentHeightCssPx = webView.contentHeight,
                scale = webView.scale,
                viewportHeightPx = webView.height
            )
            if (scrollableRange > 0) {
                val targetY = calculateTargetScrollY(targetRatio, scrollableRange)
                webView.scrollTo(0, targetY)
                onRestoreFinished()
            } else if (attempt + 1 < MAX_RESTORE_ATTEMPTS) {
                webView.postDelayed(
                    {
                        attemptRestore(
                            webView = webView,
                            targetRatio = targetRatio,
                            attempt = attempt + 1,
                            onRestoreFinished = onRestoreFinished
                        )
                    },
                    RESTORE_RETRY_DELAY_MS
                )
            } else {
                onRestoreFinished()
            }
        }
    }
}
