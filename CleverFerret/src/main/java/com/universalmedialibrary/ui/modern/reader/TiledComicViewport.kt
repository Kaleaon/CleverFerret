@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.modern.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.universalmedialibrary.data.preferences.ComicBorderCropMode
import com.universalmedialibrary.ui.modern.components.CFEmptyState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val TILED_VIEWPORT_TAG = "TiledComicViewport"
private const val MIN_ZOOM_SCALE = 1.0f
private const val DEFAULT_MAX_ZOOM_SCALE = 8.0f
private const val ZOOM_ACTIVE_EPSILON = 1.02f
private const val EDGE_HANDOFF_EPSILON = 2.0f
private const val BASE_BITMAP_MAX_DIM = 1536
private const val TILE_MIN_SCALE_THRESHOLD = 1.15f
private const val DOUBLE_TAP_TIMEOUT_MS = 260L
private const val DOUBLE_TAP_SLOP_PX = 64f
private const val TAP_MOVEMENT_SLOP_PX = 18f
private const val MIN_FLING_VELOCITY_PX = 250f
private const val DEFAULT_WEBTOON_ASPECT = 0.68f
private const val MIN_WEBTOON_ASPECT = 0.25f
private const val MAX_WEBTOON_ASPECT = 3.0f
private const val TILE_PADDING_RATIO = 0.12f

/**
 * Pure viewport geometry, tile sampling, and pager edge-handoff math.
 */
object TiledViewportMath {

    fun computeFittedContentSize(
        sourceWidth: Int,
        sourceHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int
    ): IntSize {
        val validSource = sourceWidth > 0 && sourceHeight > 0
        val validViewport = viewportWidth > 0 && viewportHeight > 0
        if (!validSource || !validViewport) {
            return IntSize(viewportWidth.coerceAtLeast(1), viewportHeight.coerceAtLeast(1))
        }
        val sourceAspect = sourceWidth.toFloat() / sourceHeight.toFloat()
        val viewAspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        return if (sourceAspect > viewAspect) {
            val w = viewportWidth
            val h = (viewportWidth / sourceAspect).roundToInt().coerceAtLeast(1)
            IntSize(w, h)
        } else {
            val h = viewportHeight
            val w = (viewportHeight * sourceAspect).roundToInt().coerceAtLeast(1)
            IntSize(w, h)
        }
    }

    fun maxPanOffset(
        scale: Float,
        viewportSize: IntSize,
        fittedContentSize: IntSize
    ): Offset {
        val scaledW = fittedContentSize.width * scale
        val scaledH = fittedContentSize.height * scale
        val maxX = max(0f, (scaledW - viewportSize.width) / 2f)
        val maxY = max(0f, (scaledH - viewportSize.height) / 2f)
        return Offset(maxX, maxY)
    }

    fun clampOffset(
        offset: Offset,
        scale: Float,
        viewportSize: IntSize,
        fittedContentSize: IntSize
    ): Offset {
        if (scale <= MIN_ZOOM_SCALE) return Offset.Zero
        val maxPan = maxPanOffset(scale, viewportSize, fittedContentSize)
        return Offset(
            x = offset.x.coerceIn(-maxPan.x, maxPan.x),
            y = offset.y.coerceIn(-maxPan.y, maxPan.y)
        )
    }

    fun computeNextDoubleTapScale(
        currentScale: Float,
        presetScale: Float,
        maxScale: Float = DEFAULT_MAX_ZOOM_SCALE
    ): Float {
        return if (currentScale > ZOOM_ACTIVE_EPSILON) {
            MIN_ZOOM_SCALE
        } else {
            presetScale.coerceIn(MIN_ZOOM_SCALE, maxScale)
        }
    }

    fun computeTileSampleSize(
        regionWidth: Int,
        regionHeight: Int,
        targetWidth: Int,
        targetHeight: Int
    ): Int {
        val validRegion = regionWidth > 0 && regionHeight > 0
        val validTarget = targetWidth > 0 && targetHeight > 0
        if (!validRegion || !validTarget) return 1
        var sample = 1
        while ((regionWidth / (sample * 2)) >= targetWidth &&
            (regionHeight / (sample * 2)) >= targetHeight
        ) {
            sample *= 2
        }
        return sample
    }

    /**
     * Compute the source-image sub-rectangle visible inside the viewport (with small padding).
     */
    fun computeVisibleSourceRect(
        sourceRect: Rect,
        scale: Float,
        panOffset: Offset,
        viewportSize: IntSize,
        fittedContentSize: IntSize
    ): Rect {
        val srcW = sourceRect.width().coerceAtLeast(1)
        val srcH = sourceRect.height().coerceAtLeast(1)
        val scaledW = (fittedContentSize.width * scale).coerceAtLeast(1f)
        val scaledH = (fittedContentSize.height * scale).coerceAtLeast(1f)

        val contentLeft = (viewportSize.width - scaledW) / 2f + panOffset.x
        val contentTop = (viewportSize.height - scaledH) / 2f + panOffset.y

        val normLeft = ((0f - contentLeft) / scaledW).coerceIn(0f, 1f)
        val normTop = ((0f - contentTop) / scaledH).coerceIn(0f, 1f)
        val normRight = ((viewportSize.width - contentLeft) / scaledW).coerceIn(0f, 1f)
        val normBottom = ((viewportSize.height - contentTop) / scaledH).coerceIn(0f, 1f)

        val padX = (normRight - normLeft) * TILE_PADDING_RATIO
        val padY = (normBottom - normTop) * TILE_PADDING_RATIO

        val paddedLeft = (normLeft - padX).coerceIn(0f, 1f)
        val paddedTop = (normTop - padY).coerceIn(0f, 1f)
        val paddedRight = (normRight + padX).coerceIn(paddedLeft, 1f)
        val paddedBottom = (normBottom + padY).coerceIn(paddedTop, 1f)

        val left = sourceRect.left + floor(paddedLeft * srcW).toInt()
        val top = sourceRect.top + floor(paddedTop * srcH).toInt()
        val right = sourceRect.left + ceil(paddedRight * srcW).toInt()
        val bottom = sourceRect.top + ceil(paddedBottom * srcH).toInt()

        return Rect(
            left.coerceIn(sourceRect.left, sourceRect.right - 1),
            top.coerceIn(sourceRect.top, sourceRect.bottom - 1),
            right.coerceIn(left + 1, sourceRect.right),
            bottom.coerceIn(top + 1, sourceRect.bottom)
        )
    }

    /**
     * Decide whether the zoomed viewport should consume a single-finger drag or hand it off
     * to the parent HorizontalPager / VerticalPager / LazyColumn at the zoomed edge.
     */
    fun shouldConsumePanForEdgeHandoff(
        scale: Float,
        currentOffset: Offset,
        panDelta: Offset,
        maxOffset: Offset,
        isVerticalParent: Boolean
    ): Boolean {
        if (scale <= ZOOM_ACTIVE_EPSILON) return false
        return if (isVerticalParent) {
            val dominantVertical = abs(panDelta.y) > abs(panDelta.x)
            if (!dominantVertical) {
                maxOffset.x > EDGE_HANDOFF_EPSILON
            } else {
                val atTop = currentOffset.y >= maxOffset.y - EDGE_HANDOFF_EPSILON && panDelta.y > 0f
                val atBottom = currentOffset.y <= -maxOffset.y + EDGE_HANDOFF_EPSILON && panDelta.y < 0f
                !atTop && !atBottom
            }
        } else {
            val dominantHorizontal = abs(panDelta.x) > abs(panDelta.y)
            if (!dominantHorizontal) {
                maxOffset.y > EDGE_HANDOFF_EPSILON
            } else {
                val atLeft = currentOffset.x >= maxOffset.x - EDGE_HANDOFF_EPSILON && panDelta.x > 0f
                val atRight = currentOffset.x <= -maxOffset.x + EDGE_HANDOFF_EPSILON && panDelta.x < 0f
                !atLeft && !atRight
            }
        }
    }
}

/**
 * Configuration bundle for [TiledComicViewport] to stay within Detekt parameter limits.
 */
data class TiledViewportConfig(
    val borderCropMode: ComicBorderCropMode = ComicBorderCropMode.OFF,
    val doubleTapZoomScale: Float = 2.5f,
    val maxZoomScale: Float = DEFAULT_MAX_ZOOM_SCALE,
    val isVerticalParent: Boolean = false,
    val fitWidth: Boolean = false,
    val externalZoomTrigger: Int = 0,
    val requestedZoomScale: Float? = null
)

private data class DecodedTile(
    val sourceRect: Rect,
    val bitmap: Bitmap
)

private data class TiledCanvasRenderParams(
    val baseBitmap: Bitmap,
    val activeSourceRect: Rect,
    val fullImageSize: IntSize,
    val detailTile: DecodedTile?,
    val scale: Float,
    val panOffset: Offset,
    val fittedSize: IntSize
)

/**
 * Hardware-friendly tiled subsampling comic page viewport backed by [BitmapRegionDecoder],
 * with graceful fallback to [ComicViewerNavigation.decodeSampledBitmap].
 */
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun TiledComicViewport(
    file: File,
    pageNumber: Int,
    analysisCache: ComicPageAnalysisCache,
    config: TiledViewportConfig = TiledViewportConfig(),
    onZoomChanged: (Float) -> Unit = {},
    onTap: (Offset, IntSize) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val cropEnabled = config.borderCropMode != ComicBorderCropMode.OFF

    var analysis by remember(file, config.borderCropMode) {
        mutableStateOf(analysisCache.getCached(file, config.borderCropMode))
    }
    var regionDecoder by remember(file) { mutableStateOf<BitmapRegionDecoder?>(null) }
    var baseBitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var detailTile by remember(file) { mutableStateOf<DecodedTile?>(null) }
    var isLoading by remember(file) { mutableStateOf(true) }
    var retryCounter by remember(file) { mutableIntStateOf(0) }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember(file) { mutableFloatStateOf(MIN_ZOOM_SCALE) }
    val panAnimatable = remember(file) { Animatable(Offset.Zero, Offset.VectorConverter) }

    LaunchedEffect(file, config.borderCropMode) {
        analysis = analysisCache.analyze(file, config.borderCropMode)
    }

    LaunchedEffect(file, retryCounter) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            openDecoderAndBaseBitmap(file)
        }
        replaceDecoderAndBase(
            oldDecoder = regionDecoder,
            oldBase = baseBitmap,
            oldTile = detailTile,
            newDecoder = loaded.first,
            newBase = loaded.second
        )
        regionDecoder = loaded.first
        baseBitmap = loaded.second
        detailTile = null
        isLoading = false
    }

    LaunchedEffect(config.externalZoomTrigger) {
        if (config.externalZoomTrigger > 0) {
            val target = config.requestedZoomScale
                ?: TiledViewportMath.computeNextDoubleTapScale(
                    currentScale = scale,
                    presetScale = config.doubleTapZoomScale,
                    maxScale = config.maxZoomScale
                )
            scale = target.coerceIn(MIN_ZOOM_SCALE, config.maxZoomScale)
            if (scale <= ZOOM_ACTIVE_EPSILON) {
                panAnimatable.snapTo(Offset.Zero)
            }
            onZoomChanged(scale)
        }
    }

    DisposableEffect(file) {
        onDispose {
            recycleQuietly(detailTile?.bitmap)
            recycleQuietly(baseBitmap)
            runCatching { regionDecoder?.recycle() }
            detailTile = null
            baseBitmap = null
            regionDecoder = null
        }
    }

    val activeSourceRect = remember(analysis, baseBitmap, cropEnabled) {
        resolveActiveSourceRect(analysis, baseBitmap, cropEnabled)
    }

    val fittedSize = remember(activeSourceRect, viewportSize) {
        TiledViewportMath.computeFittedContentSize(
            sourceWidth = activeSourceRect.width(),
            sourceHeight = activeSourceRect.height(),
            viewportWidth = viewportSize.width,
            viewportHeight = viewportSize.height
        )
    }

    // Re-decode crisp tile whenever zoomed in, panned, or crop toggled.
    LaunchedEffect(
        regionDecoder,
        activeSourceRect,
        scale,
        panAnimatable.value,
        viewportSize
    ) {
        val decoder = regionDecoder ?: return@LaunchedEffect
        if (viewportSize.width <= 0 || viewportSize.height <= 0) return@LaunchedEffect
        val shouldDecodeTile = scale >= TILE_MIN_SCALE_THRESHOLD || cropEnabled
        if (!shouldDecodeTile) {
            recycleQuietly(detailTile?.bitmap)
            detailTile = null
            return@LaunchedEffect
        }
        val visibleRect = TiledViewportMath.computeVisibleSourceRect(
            sourceRect = activeSourceRect,
            scale = scale,
            panOffset = panAnimatable.value,
            viewportSize = viewportSize,
            fittedContentSize = fittedSize
        )
        val decoded = withContext(Dispatchers.IO) {
            decodeTileRegion(decoder, visibleRect, viewportSize)
        }
        if (decoded != null) {
            val prev = detailTile?.bitmap
            detailTile = DecodedTile(visibleRect, decoded)
            if (prev !== decoded) recycleQuietly(prev)
        }
    }

    val aspect = analysis?.effectiveAspectRatio(cropEnabled) ?: DEFAULT_WEBTOON_ASPECT
    val containerModifier = if (config.fitWidth) {
        modifier
            .fillMaxWidth()
            .aspectRatio(aspect.coerceIn(MIN_WEBTOON_ASPECT, MAX_WEBTOON_ASPECT))
    } else {
        modifier.fillMaxSize()
    }

    Box(
        modifier = containerModifier
            .onSizeChanged { viewportSize = it }
            .pointerInput(file, config.maxZoomScale, config.doubleTapZoomScale, config.isVerticalParent, fittedSize) {
                detectTiledGestures(
                    scope = scope,
                    getScale = { scale },
                    setScale = { updated ->
                        scale = updated
                        onZoomChanged(updated)
                    },
                    panAnimatable = panAnimatable,
                    getViewportSize = { viewportSize },
                    getFittedSize = { fittedSize },
                    config = config,
                    onSingleTap = { pos -> onTap(pos, viewportSize) }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val base = baseBitmap
        when {
            base != null && !base.isRecycled -> {
                TiledCanvasRenderer(
                    params = TiledCanvasRenderParams(
                        baseBitmap = base,
                        activeSourceRect = activeSourceRect,
                        fullImageSize = IntSize(
                            (analysis?.width ?: base.width).coerceAtLeast(1),
                            (analysis?.height ?: base.height).coerceAtLeast(1)
                        ),
                        detailTile = detailTile,
                        scale = scale,
                        panOffset = panAnimatable.value,
                        fittedSize = fittedSize
                    )
                )
            }
            isLoading -> CircularProgressIndicator()
            else -> CFEmptyState(
                icon = Icons.Default.Error,
                title = "Failed to Load Page",
                body = "Page $pageNumber could not be decoded.",
                actionLabel = "Retry",
                onAction = { retryCounter += 1 }
            )
        }
    }
}

@Composable
private fun TiledCanvasRenderer(params: TiledCanvasRenderParams) {
    val baseBitmap = params.baseBitmap
    val activeSourceRect = params.activeSourceRect
    val fullImageSize = params.fullImageSize
    val detailTile = params.detailTile
    val scale = params.scale
    val panOffset = params.panOffset
    val fittedSize = params.fittedSize
    Canvas(modifier = Modifier.fillMaxSize()) {
        val scaledW = fittedSize.width * scale
        val scaledH = fittedSize.height * scale
        val dstLeft = ((size.width - scaledW) / 2f + panOffset.x).roundToInt()
        val dstTop = ((size.height - scaledH) / 2f + panOffset.y).roundToInt()
        val dstSize = IntSize(scaledW.roundToInt().coerceAtLeast(1), scaledH.roundToInt().coerceAtLeast(1))

        val scaleXToBase = baseBitmap.width.toFloat() / fullImageSize.width.toFloat()
        val scaleYToBase = baseBitmap.height.toFloat() / fullImageSize.height.toFloat()
        val baseSrcLeft = (activeSourceRect.left * scaleXToBase).roundToInt().coerceIn(0, baseBitmap.width - 1)
        val baseSrcTop = (activeSourceRect.top * scaleYToBase).roundToInt().coerceIn(0, baseBitmap.height - 1)
        val baseSrcW = (activeSourceRect.width() * scaleXToBase).roundToInt()
            .coerceIn(1, baseBitmap.width - baseSrcLeft)
        val baseSrcH = (activeSourceRect.height() * scaleYToBase).roundToInt()
            .coerceIn(1, baseBitmap.height - baseSrcTop)

        drawImage(
            image = baseBitmap.asImageBitmap(),
            srcOffset = IntOffset(baseSrcLeft, baseSrcTop),
            srcSize = IntSize(baseSrcW, baseSrcH),
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = dstSize
        )

        val tile = detailTile
        if (tile != null && !tile.bitmap.isRecycled) {
            val activeW = activeSourceRect.width().coerceAtLeast(1).toFloat()
            val activeH = activeSourceRect.height().coerceAtLeast(1).toFloat()
            val relL = (tile.sourceRect.left - activeSourceRect.left) / activeW
            val relT = (tile.sourceRect.top - activeSourceRect.top) / activeH
            val relW = tile.sourceRect.width() / activeW
            val relH = tile.sourceRect.height() / activeH

            val tileDstLeft = (dstLeft + relL * scaledW).roundToInt()
            val tileDstTop = (dstTop + relT * scaledH).roundToInt()
            val tileDstW = (relW * scaledW).roundToInt().coerceAtLeast(1)
            val tileDstH = (relH * scaledH).roundToInt().coerceAtLeast(1)

            drawImage(
                image = tile.bitmap.asImageBitmap(),
                dstOffset = IntOffset(tileDstLeft, tileDstTop),
                dstSize = IntSize(tileDstW, tileDstH)
            )
        }
    }
}

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
private suspend fun PointerInputScope.detectTiledGestures(
    scope: CoroutineScope,
    getScale: () -> Float,
    setScale: (Float) -> Unit,
    panAnimatable: Animatable<Offset, *>,
    getViewportSize: () -> IntSize,
    getFittedSize: () -> IntSize,
    config: TiledViewportConfig,
    onSingleTap: (Offset) -> Unit
) {
    var lastTapTime = 0L
    var lastTapPos = Offset.Zero

    awaitEachGesture {
        val firstDown = awaitFirstDown(requireUnconsumed = false)
        val downPos = firstDown.position
        var totalDrag = 0f
        var wasMultiTouch = false
        val velocityTracker = VelocityTracker()
        velocityTracker.addPosition(firstDown.uptimeMillis, firstDown.position)

        do {
            val event = awaitPointerEvent()
            val activePointers = event.changes.count { it.pressed }
            if (activePointers > 1) {
                wasMultiTouch = true
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = false)
                val currentScale = getScale()
                val newScale = (currentScale * zoomChange).coerceIn(MIN_ZOOM_SCALE, config.maxZoomScale)
                val viewSize = getViewportSize()
                val fitted = getFittedSize()
                val center = Offset(viewSize.width / 2f, viewSize.height / 2f)
                val scaleFactor = if (currentScale > 0f) newScale / currentScale else 1f
                val rawOffset = (panAnimatable.value + panChange) * scaleFactor +
                    (center - centroid) * (scaleFactor - 1f)
                val clamped = TiledViewportMath.clampOffset(rawOffset, newScale, viewSize, fitted)
                setScale(newScale)
                scope.launch { panAnimatable.snapTo(clamped) }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } else if (activePointers == 1) {
                val change = event.changes.first()
                val delta = change.position - change.previousPosition
                totalDrag += delta.getDistance()
                velocityTracker.addPosition(change.uptimeMillis, change.position)

                val currentScale = getScale()
                val viewSize = getViewportSize()
                val fitted = getFittedSize()
                val maxPan = TiledViewportMath.maxPanOffset(currentScale, viewSize, fitted)
                val shouldConsume = TiledViewportMath.shouldConsumePanForEdgeHandoff(
                    scale = currentScale,
                    currentOffset = panAnimatable.value,
                    panDelta = delta,
                    maxOffset = maxPan,
                    isVerticalParent = config.isVerticalParent
                )
                if (shouldConsume && delta != Offset.Zero) {
                    val clamped = TiledViewportMath.clampOffset(
                        offset = panAnimatable.value + delta,
                        scale = currentScale,
                        viewportSize = viewSize,
                        fittedContentSize = fitted
                    )
                    scope.launch { panAnimatable.snapTo(clamped) }
                    change.consume()
                }
            }
        } while (event.changes.any { it.pressed })

        val now = System.currentTimeMillis()
        if (!wasMultiTouch && totalDrag < TAP_MOVEMENT_SLOP_PX) {
            val isDoubleTap = (now - lastTapTime) <= DOUBLE_TAP_TIMEOUT_MS &&
                (downPos - lastTapPos).getDistance() <= DOUBLE_TAP_SLOP_PX
            if (isDoubleTap) {
                lastTapTime = 0L
                val nextScale = TiledViewportMath.computeNextDoubleTapScale(
                    currentScale = getScale(),
                    presetScale = config.doubleTapZoomScale,
                    maxScale = config.maxZoomScale
                )
                val viewSize = getViewportSize()
                val fitted = getFittedSize()
                val targetOffset = if (nextScale <= ZOOM_ACTIVE_EPSILON) {
                    Offset.Zero
                } else {
                    val center = Offset(viewSize.width / 2f, viewSize.height / 2f)
                    TiledViewportMath.clampOffset(
                        offset = (center - downPos) * (nextScale - 1f),
                        scale = nextScale,
                        viewportSize = viewSize,
                        fittedContentSize = fitted
                    )
                }
                setScale(nextScale)
                scope.launch { panAnimatable.animateTo(targetOffset) }
            } else {
                lastTapTime = now
                lastTapPos = downPos
                onSingleTap(downPos)
            }
        } else if (!wasMultiTouch && getScale() > ZOOM_ACTIVE_EPSILON) {
            val velocity = velocityTracker.calculateVelocity()
            val speed = Offset(velocity.x, velocity.y).getDistance()
            if (speed >= MIN_FLING_VELOCITY_PX) {
                val viewSize = getViewportSize()
                val fitted = getFittedSize()
                val maxPan = TiledViewportMath.maxPanOffset(getScale(), viewSize, fitted)
                scope.launch {
                    panAnimatable.updateBounds(
                        lowerBound = Offset(-maxPan.x, -maxPan.y),
                        upperBound = Offset(maxPan.x, maxPan.y)
                    )
                    panAnimatable.animateDecay(
                        initialVelocity = Offset(velocity.x, velocity.y),
                        animationSpec = exponentialDecay()
                    )
                }
            }
        }
    }
}

private fun openDecoderAndBaseBitmap(file: File): Pair<BitmapRegionDecoder?, Bitmap?> {
    val decoder = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(file.absolutePath)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        }
    }.onFailure { error ->
        Log.w(TILED_VIEWPORT_TAG, "BitmapRegionDecoder unavailable for ${file.name}, using fallback", error)
    }.getOrNull()

    val base = ComicViewerNavigation.decodeSampledBitmap(
        file = file,
        maxWidth = BASE_BITMAP_MAX_DIM,
        maxHeight = BASE_BITMAP_MAX_DIM
    )
    return decoder to base
}

private fun decodeTileRegion(
    decoder: BitmapRegionDecoder,
    region: Rect,
    viewportSize: IntSize
): Bitmap? {
    if (region.width() <= 0 || region.height() <= 0) return null
    val sampleSize = TiledViewportMath.computeTileSampleSize(
        regionWidth = region.width(),
        regionHeight = region.height(),
        targetWidth = viewportSize.width,
        targetHeight = viewportSize.height
    )
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return runCatching {
        synchronized(decoder) {
            if (!decoder.isRecycled) decoder.decodeRegion(region, options) else null
        }
    }.onFailure { error ->
        Log.w(TILED_VIEWPORT_TAG, "Failed to decode region $region", error)
    }.getOrNull()
}

private fun resolveActiveSourceRect(
    analysis: ComicPageAnalysis?,
    baseBitmap: Bitmap?,
    cropEnabled: Boolean
): Rect {
    if (analysis != null && analysis.width > 0 && analysis.height > 0) {
        return analysis.toSourceRect(cropEnabled)
    }
    val w = (baseBitmap?.width ?: 1).coerceAtLeast(1)
    val h = (baseBitmap?.height ?: 1).coerceAtLeast(1)
    return Rect(0, 0, w, h)
}

private fun replaceDecoderAndBase(
    oldDecoder: BitmapRegionDecoder?,
    oldBase: Bitmap?,
    oldTile: DecodedTile?,
    newDecoder: BitmapRegionDecoder?,
    newBase: Bitmap?
) {
    if (oldTile != null) recycleQuietly(oldTile.bitmap)
    if (oldBase != null && oldBase !== newBase) recycleQuietly(oldBase)
    if (oldDecoder != null && oldDecoder !== newDecoder) {
        runCatching { oldDecoder.recycle() }
    }
}

private fun recycleQuietly(bitmap: Bitmap?) {
    if (bitmap != null && !bitmap.isRecycled) {
        bitmap.recycle()
    }
}
