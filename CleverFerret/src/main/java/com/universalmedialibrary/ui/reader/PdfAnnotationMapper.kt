package com.universalmedialibrary.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.universalmedialibrary.data.local.entity.AnnotationColor
import com.universalmedialibrary.data.local.entity.AnnotationStyle
import com.universalmedialibrary.data.local.entity.EnhancedAnnotation
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val PDF_ANNOTATION_TAG = "pdf_annotation"
private const val PDF_GEOMETRY_TAG_PREFIX = "pdf_geom:"
private const val DEFAULT_NORM_X = 0.1f
private const val DEFAULT_NORM_WIDTH = 0.25f
private const val DEFAULT_NORM_HEIGHT = 0.04f
private const val COLOR_GREEN_HEX = 0xFF4CAF50
private const val COLOR_BLUE_HEX = 0xFF2196F3
private const val COLOR_RED_HEX = 0xFFF44336
private const val COLOR_PURPLE_HEX = 0xFF9C27B0
private const val COLOR_ORANGE_HEX = 0xFFFF9800
private const val COLOR_PINK_HEX = 0xFFE91E63
private const val COLOR_GRAY_HEX = 0xFF9E9E9E
private const val COLOR_YELLOW_HEX = 0xFFFFEB3B

private val pdfGeometryJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

@Serializable
internal data class NormalizedPoint(
    val x: Float,
    val y: Float
)

@Serializable
internal data class PdfAnnotationGeometry(
    val type: String,
    val x: Float,
    val y: Float,
    val width: Float? = null,
    val height: Float? = null,
    val points: List<NormalizedPoint> = emptyList()
)

internal fun Float.clampNormalized(): Float = coerceIn(0f, 1f)

internal fun Offset.clampNormalized(): Offset = Offset(x.clampNormalized(), y.clampNormalized())

internal fun Size.clampNormalized(): Size = Size(width.clampNormalized(), height.clampNormalized())

internal fun Color.toAnnotationColor(): AnnotationColor = when (this) {
    Color.Yellow, Color(COLOR_YELLOW_HEX) -> AnnotationColor.YELLOW
    Color.Green, Color(COLOR_GREEN_HEX) -> AnnotationColor.GREEN
    Color.Blue, Color(COLOR_BLUE_HEX) -> AnnotationColor.BLUE
    Color.Red, Color(COLOR_RED_HEX) -> AnnotationColor.RED
    Color.Magenta, Color(COLOR_PURPLE_HEX) -> AnnotationColor.PURPLE
    Color(COLOR_ORANGE_HEX) -> AnnotationColor.ORANGE
    Color(COLOR_PINK_HEX) -> AnnotationColor.PINK
    Color.Gray, Color(COLOR_GRAY_HEX) -> AnnotationColor.GRAY
    else -> AnnotationColor.YELLOW
}

internal fun AnnotationColor.toComposeColor(): Color = when (this) {
    AnnotationColor.YELLOW -> Color(COLOR_YELLOW_HEX)
    AnnotationColor.GREEN -> Color(COLOR_GREEN_HEX)
    AnnotationColor.BLUE -> Color(COLOR_BLUE_HEX)
    AnnotationColor.RED -> Color(COLOR_RED_HEX)
    AnnotationColor.PURPLE -> Color(COLOR_PURPLE_HEX)
    AnnotationColor.ORANGE -> Color(COLOR_ORANGE_HEX)
    AnnotationColor.PINK -> Color(COLOR_PINK_HEX)
    AnnotationColor.GRAY -> Color(COLOR_GRAY_HEX)
}

internal fun AnnotationType.toAnnotationStyle(): AnnotationStyle = when (this) {
    AnnotationType.HIGHLIGHT -> AnnotationStyle.HIGHLIGHT
    AnnotationType.NOTE -> AnnotationStyle.NOTE
    AnnotationType.STRIKETHROUGH -> AnnotationStyle.STRIKETHROUGH
    AnnotationType.DRAWING -> AnnotationStyle.UNDERLINE
}

internal fun Annotation.toEnhancedAnnotation(
    itemId: Long,
    annotationId: Long = 0L
): EnhancedAnnotation {
    val normPosition = position.clampNormalized()
    val normSize = size?.clampNormalized()
    val normPoints = normalizedPoints.map { pt ->
        NormalizedPoint(pt.x.clampNormalized(), pt.y.clampNormalized())
    }
    val geometry = PdfAnnotationGeometry(
        type = type.name,
        x = normPosition.x,
        y = normPosition.y,
        width = normSize?.width,
        height = normSize?.height,
        points = normPoints
    )
    val encodedGeometry = pdfGeometryJson.encodeToString(geometry)
    val now = System.currentTimeMillis()
    return EnhancedAnnotation(
        annotationId = annotationId,
        itemId = itemId,
        text = content,
        note = content.takeIf { it.isNotBlank() },
        pageNumber = pageNumber,
        position = normPosition.y,
        colorTag = color.toAnnotationColor(),
        stylePreset = type.toAnnotationStyle(),
        createdAt = timestamp,
        modifiedAt = now,
        tags = listOf(PDF_ANNOTATION_TAG, "$PDF_GEOMETRY_TAG_PREFIX$encodedGeometry")
    )
}

private fun resolvePdfAnnotationType(
    geometry: PdfAnnotationGeometry?,
    stylePreset: AnnotationStyle
): AnnotationType {
    val fromGeometry = geometry?.type?.let { name ->
        AnnotationType.entries.firstOrNull { it.name == name }
    }
    if (fromGeometry != null) return fromGeometry
    return when (stylePreset) {
        AnnotationStyle.HIGHLIGHT -> AnnotationType.HIGHLIGHT
        AnnotationStyle.NOTE, AnnotationStyle.BOOKMARK -> AnnotationType.NOTE
        AnnotationStyle.STRIKETHROUGH -> AnnotationType.STRIKETHROUGH
        AnnotationStyle.UNDERLINE -> AnnotationType.DRAWING
    }
}

private fun resolvePdfAnnotationSize(
    geometry: PdfAnnotationGeometry?,
    type: AnnotationType
): Size? {
    val width = geometry?.width
    val height = geometry?.height
    return when {
        width != null && height != null -> Size(width.clampNormalized(), height.clampNormalized())
        type == AnnotationType.HIGHLIGHT || type == AnnotationType.STRIKETHROUGH ->
            Size(DEFAULT_NORM_WIDTH, DEFAULT_NORM_HEIGHT)
        else -> null
    }
}

internal fun EnhancedAnnotation.toPdfAnnotation(): Annotation {
    val geometry = tags.firstOrNull { it.startsWith(PDF_GEOMETRY_TAG_PREFIX) }
        ?.removePrefix(PDF_GEOMETRY_TAG_PREFIX)
        ?.let { raw -> runCatching { pdfGeometryJson.decodeFromString<PdfAnnotationGeometry>(raw) }.getOrNull() }

    val resolvedType = resolvePdfAnnotationType(geometry, stylePreset)
    val resolvedPosition = geometry?.let { Offset(it.x.clampNormalized(), it.y.clampNormalized()) }
        ?: Offset(DEFAULT_NORM_X, position.clampNormalized())
    val resolvedSize = resolvePdfAnnotationSize(geometry, resolvedType)
    val resolvedPoints = geometry?.points
        ?.map { Offset(it.x.clampNormalized(), it.y.clampNormalized()) }
        ?: emptyList()
    val resolvedContent = note?.takeIf { it.isNotBlank() } ?: text

    return Annotation(
        id = annotationId,
        type = resolvedType,
        pageNumber = (pageNumber ?: 1).coerceAtLeast(1),
        content = resolvedContent,
        position = resolvedPosition,
        size = resolvedSize,
        color = colorTag.toComposeColor(),
        timestamp = createdAt,
        normalizedPoints = resolvedPoints
    )
}
