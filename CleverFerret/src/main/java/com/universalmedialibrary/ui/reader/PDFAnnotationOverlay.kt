package com.universalmedialibrary.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val HIGHLIGHT_ALPHA = 0.4f
private const val DEFAULT_HIGHLIGHT_WIDTH = 0.25f
private const val DEFAULT_HIGHLIGHT_HEIGHT = 0.04f
private const val DEFAULT_STRIKETHROUGH_WIDTH = 0.25f
private const val MIN_DRAG_FRACTION = 0.01f
private const val NOTE_HIT_RADIUS_FRACTION = 0.045f
private const val LINE_HIT_TOLERANCE_FRACTION = 0.03f
private const val DRAWING_HIT_TOLERANCE_FRACTION = 0.035f
private val DRAWING_STROKE_WIDTH = 4.dp
private val STRIKETHROUGH_STROKE_WIDTH = 3.dp
private val NOTE_PIN_RADIUS = 12.dp
private val NOTE_INNER_DOT_RADIUS = 4.dp

/**
 * Hit-tests a normalized tap point [normalizedPoint] in `[0f..1f]` against [annotations]
 * on the current page. Returns the topmost matching annotation or `null`.
 */
internal fun findAnnotationAtNormalizedPoint(
    annotations: List<Annotation>,
    normalizedPoint: Offset
): Annotation? {
    for (annotation in annotations.asReversed()) {
        val hit = when (annotation.type) {
            AnnotationType.NOTE -> {
                hypot(
                    normalizedPoint.x - annotation.position.x,
                    normalizedPoint.y - annotation.position.y
                ) <= NOTE_HIT_RADIUS_FRACTION
            }
            AnnotationType.HIGHLIGHT -> {
                val width = annotation.size?.width ?: DEFAULT_HIGHLIGHT_WIDTH
                val height = annotation.size?.height ?: DEFAULT_HIGHLIGHT_HEIGHT
                val rect = Rect(
                    offset = annotation.position,
                    size = Size(width, height)
                )
                rect.contains(normalizedPoint)
            }
            AnnotationType.STRIKETHROUGH -> {
                val width = annotation.size?.width ?: DEFAULT_STRIKETHROUGH_WIDTH
                val inX = normalizedPoint.x in annotation.position.x..(annotation.position.x + width)
                val inY = abs(normalizedPoint.y - annotation.position.y) <= LINE_HIT_TOLERANCE_FRACTION
                inX && inY
            }
            AnnotationType.DRAWING -> {
                annotation.normalizedPoints.any { point ->
                    hypot(normalizedPoint.x - point.x, normalizedPoint.y - point.y) <= DRAWING_HIT_TOLERANCE_FRACTION
                }
            }
        }
        if (hit) return annotation
    }
    return null
}

private fun Offset.toNormalized(canvasWidth: Float, canvasHeight: Float): Offset {
    if (canvasWidth <= 0f || canvasHeight <= 0f) return Offset.Zero
    return Offset(
        x = (x / canvasWidth).clampNormalized(),
        y = (y / canvasHeight).clampNormalized()
    )
}

private fun buildScaledPath(normalizedPoints: List<Offset>, canvasSize: Size): Path {
    return Path().apply {
        normalizedPoints.forEachIndexed { index, point ->
            val px = point.x * canvasSize.width
            val py = point.y * canvasSize.height
            if (index == 0) moveTo(px, py) else lineTo(px, py)
        }
    }
}

private fun DrawScope.drawPersistedAnnotation(annotation: Annotation) {
    when (annotation.type) {
        AnnotationType.HIGHLIGHT -> {
            val topLeft = Offset(
                x = annotation.position.x * size.width,
                y = annotation.position.y * size.height
            )
            val normW = annotation.size?.width ?: DEFAULT_HIGHLIGHT_WIDTH
            val normH = annotation.size?.height ?: DEFAULT_HIGHLIGHT_HEIGHT
            drawRect(
                color = annotation.color.copy(alpha = HIGHLIGHT_ALPHA),
                topLeft = topLeft,
                size = Size(normW * size.width, normH * size.height)
            )
        }
        AnnotationType.DRAWING -> {
            val scaledPath = if (annotation.normalizedPoints.isNotEmpty()) {
                buildScaledPath(annotation.normalizedPoints, size)
            } else {
                annotation.path
            }
            scaledPath?.let { path ->
                drawPath(
                    path = path,
                    color = annotation.color,
                    style = Stroke(width = DRAWING_STROKE_WIDTH.toPx())
                )
            }
        }
        AnnotationType.NOTE -> {
            val center = Offset(
                x = annotation.position.x * size.width,
                y = annotation.position.y * size.height
            )
            drawCircle(
                color = annotation.color,
                radius = NOTE_PIN_RADIUS.toPx(),
                center = center
            )
            drawCircle(
                color = Color.White,
                radius = NOTE_INNER_DOT_RADIUS.toPx(),
                center = center
            )
        }
        AnnotationType.STRIKETHROUGH -> {
            val startX = annotation.position.x * size.width
            val y = annotation.position.y * size.height
            val normW = annotation.size?.width ?: DEFAULT_STRIKETHROUGH_WIDTH
            val endX = (annotation.position.x + normW).clampNormalized() * size.width
            drawLine(
                color = annotation.color,
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = STRIKETHROUGH_STROKE_WIDTH.toPx()
            )
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod", "LongParameterList")
@Composable
fun PDFAnnotationOverlay(
    annotations: List<Annotation>,
    annotationTool: AnnotationTool,
    onAnnotationCreated: (Annotation) -> Unit,
    currentPage: Int,
    isInteractive: Boolean = true,
    onAnnotationSelected: (Annotation) -> Unit = {}
) {
    var activeDrawPoints by remember(currentPage, annotationTool, isInteractive) {
        mutableStateOf<List<Offset>>(emptyList())
    }
    var dragStartNorm by remember(currentPage, annotationTool, isInteractive) {
        mutableStateOf<Offset?>(null)
    }
    var dragCurrentNorm by remember(currentPage, annotationTool, isInteractive) {
        mutableStateOf<Offset?>(null)
    }
    var pendingNotePosition by remember(currentPage) { mutableStateOf<Offset?>(null) }

    val interactionModifier = if (isInteractive) {
        Modifier
            .pointerInput(annotations, annotationTool, currentPage) {
                detectTapGestures { tapOffset ->
                    val normTap = tapOffset.toNormalized(size.width.toFloat(), size.height.toFloat())
                    val hit = findAnnotationAtNormalizedPoint(annotations, normTap)
                    if (hit != null) {
                        onAnnotationSelected(hit)
                    } else if (annotationTool == AnnotationTool.NOTE) {
                        pendingNotePosition = normTap
                    }
                }
            }
            .pointerInput(annotationTool, currentPage) {
                if (annotationTool != AnnotationTool.NOTE) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val norm = startOffset.toNormalized(size.width.toFloat(), size.height.toFloat())
                            dragStartNorm = norm
                            dragCurrentNorm = norm
                            if (annotationTool == AnnotationTool.DRAW) {
                                activeDrawPoints = listOf(norm)
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val norm = change.position.toNormalized(size.width.toFloat(), size.height.toFloat())
                            dragCurrentNorm = norm
                            if (annotationTool == AnnotationTool.DRAW) {
                                activeDrawPoints = activeDrawPoints + norm
                            }
                        },
                        onDragEnd = {
                            val start = dragStartNorm
                            val end = dragCurrentNorm
                            when (annotationTool) {
                                AnnotationTool.DRAW -> {
                                    if (activeDrawPoints.size >= 2) {
                                        onAnnotationCreated(
                                            Annotation(
                                                id = 0L,
                                                type = AnnotationType.DRAWING,
                                                pageNumber = currentPage,
                                                content = "",
                                                position = activeDrawPoints.first(),
                                                color = Color.Red,
                                                normalizedPoints = activeDrawPoints
                                            )
                                        )
                                    }
                                }
                                AnnotationTool.HIGHLIGHT -> {
                                    if (start != null && end != null) {
                                        val left = min(start.x, end.x)
                                        val top = min(start.y, end.y)
                                        val width = max(abs(end.x - start.x), MIN_DRAG_FRACTION)
                                        val height = max(abs(end.y - start.y), DEFAULT_HIGHLIGHT_HEIGHT)
                                        if (abs(end.x - start.x) >= MIN_DRAG_FRACTION ||
                                            abs(end.y - start.y) >= MIN_DRAG_FRACTION
                                        ) {
                                            onAnnotationCreated(
                                                Annotation(
                                                    id = 0L,
                                                    type = AnnotationType.HIGHLIGHT,
                                                    pageNumber = currentPage,
                                                    content = "",
                                                    position = Offset(left, top),
                                                    size = Size(width, height),
                                                    color = Color.Yellow
                                                )
                                            )
                                        }
                                    }
                                }
                                AnnotationTool.STRIKETHROUGH -> {
                                    if (start != null && end != null) {
                                        val width = abs(end.x - start.x)
                                        if (width >= MIN_DRAG_FRACTION) {
                                            onAnnotationCreated(
                                                Annotation(
                                                    id = 0L,
                                                    type = AnnotationType.STRIKETHROUGH,
                                                    pageNumber = currentPage,
                                                    content = "",
                                                    position = Offset(min(start.x, end.x), start.y),
                                                    size = Size(width, 0f),
                                                    color = Color.Red
                                                )
                                            )
                                        }
                                    }
                                }
                                AnnotationTool.NOTE -> Unit
                            }
                            activeDrawPoints = emptyList()
                            dragStartNorm = null
                            dragCurrentNorm = null
                        },
                        onDragCancel = {
                            activeDrawPoints = emptyList()
                            dragStartNorm = null
                            dragCurrentNorm = null
                        }
                    )
                }
            }
    } else {
        Modifier
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .then(interactionModifier)
    ) {
        annotations.forEach { annotation ->
            drawPersistedAnnotation(annotation)
        }

        if (isInteractive) {
            if (activeDrawPoints.size >= 2) {
                drawPath(
                    path = buildScaledPath(activeDrawPoints, size),
                    color = Color.Red,
                    style = Stroke(width = DRAWING_STROKE_WIDTH.toPx())
                )
            }
            val start = dragStartNorm
            val end = dragCurrentNorm
            if (start != null && end != null) {
                when (annotationTool) {
                    AnnotationTool.HIGHLIGHT -> {
                        val left = min(start.x, end.x) * size.width
                        val top = min(start.y, end.y) * size.height
                        val w = abs(end.x - start.x) * size.width
                        val h = max(abs(end.y - start.y), DEFAULT_HIGHLIGHT_HEIGHT) * size.height
                        drawRect(
                            color = Color.Yellow.copy(alpha = HIGHLIGHT_ALPHA),
                            topLeft = Offset(left, top),
                            size = Size(w, h)
                        )
                    }
                    AnnotationTool.STRIKETHROUGH -> {
                        val y = start.y * size.height
                        drawLine(
                            color = Color.Red,
                            start = Offset(min(start.x, end.x) * size.width, y),
                            end = Offset(max(start.x, end.x) * size.width, y),
                            strokeWidth = STRIKETHROUGH_STROKE_WIDTH.toPx()
                        )
                    }
                    AnnotationTool.DRAW, AnnotationTool.NOTE -> Unit
                }
            }
        }
    }

    pendingNotePosition?.let { notePos ->
        PdfNoteEditorDialog(
            title = "Add Note (Page $currentPage)",
            onConfirm = { text ->
                onAnnotationCreated(
                    Annotation(
                        id = 0L,
                        type = AnnotationType.NOTE,
                        pageNumber = currentPage,
                        content = text,
                        position = notePos,
                        color = Color.Blue
                    )
                )
                pendingNotePosition = null
            },
            onDismiss = { pendingNotePosition = null }
        )
    }
}
