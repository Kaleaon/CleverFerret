package com.cleverferret.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawModifierNode
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints

/**
 * Parses a hex color string (#RRGGBB or #AARRGGBB) into Compose [Color] without depending on android.graphics.Color.
 */
internal fun parseHexColor(hexString: String?): Color {
    if (hexString.isNullOrBlank()) return Color.Unspecified
    val clean = hexString.removePrefix("#")
    return try {
        when (clean.length) {
            6 -> {
                val rgb = clean.toLong(16)
                Color(0xFF000000 or rgb)
            }
            8 -> {
                val argb = clean.toLong(16)
                Color(argb)
            }
            else -> Color.Unspecified
        }
    } catch (_: Exception) {
        Color.Unspecified
    }
}

/**
 * Pre-parses all hex color entries in a [KthemeThemeAdapterV1.SemanticTheme] into a [Color] map
 * so draw-phase lookups never parse hex strings.
 */
internal fun buildParsedSemanticColorMap(
    semanticTheme: KthemeThemeAdapterV1.SemanticTheme?
): Map<String, Color> {
    if (semanticTheme == null) return emptyMap()
    val size = semanticTheme.passthroughRoles.size + semanticTheme.semanticColors.size
    if (size == 0) return emptyMap()
    val map = HashMap<String, Color>(size)
    for ((token, hex) in semanticTheme.passthroughRoles) {
        val parsed = parseHexColor(hex)
        if (parsed != Color.Unspecified) {
            map[token] = parsed
        }
    }
    for ((token, hex) in semanticTheme.semanticColors) {
        val parsed = parseHexColor(hex)
        if (parsed != Color.Unspecified) {
            map[token] = parsed
        }
    }
    return map
}

/**
 * ProxyTheme provides color tokens via getter lambdas (() -> Color).
 * Reading colors through getter lambdas inside graphics layer and draw modifiers
 * decouples visual color updates from Compose composition and layout passes.
 */
class ProxyTheme(
    val primary: () -> Color,
    val onPrimary: () -> Color,
    val primaryContainer: () -> Color = primary,
    val onPrimaryContainer: () -> Color = onPrimary,
    val inversePrimary: () -> Color = primary,
    val secondary: () -> Color = primary,
    val onSecondary: () -> Color = onPrimary,
    val secondaryContainer: () -> Color = secondary,
    val onSecondaryContainer: () -> Color = onSecondary,
    val tertiary: () -> Color = secondary,
    val onTertiary: () -> Color = onSecondary,
    val tertiaryContainer: () -> Color = tertiary,
    val onTertiaryContainer: () -> Color = onTertiary,
    val background: () -> Color,
    val onBackground: () -> Color,
    val surface: () -> Color,
    val onSurface: () -> Color,
    val surfaceVariant: () -> Color,
    val onSurfaceVariant: () -> Color,
    val surfaceTint: () -> Color = primary,
    val surfaceContainer: () -> Color = surfaceVariant,
    val surfaceContainerHigh: () -> Color = surfaceVariant,
    val surfaceContainerHighest: () -> Color = surfaceVariant,
    val surfaceContainerLow: () -> Color = surface,
    val surfaceContainerLowest: () -> Color = surface,
    val inverseSurface: () -> Color = onSurface,
    val inverseOnSurface: () -> Color = surface,
    val error: () -> Color,
    val onError: () -> Color,
    val errorContainer: () -> Color = error,
    val onErrorContainer: () -> Color = onError,
    val outline: () -> Color,
    val outlineVariant: () -> Color = outline,
    val scrim: () -> Color = { Color.Black },
    val semanticColorProvider: (String) -> (() -> Color) = { { Color.Unspecified } }
) {
    /**
     * Resolves a semantic role token to a functional getter lambda.
     */
    fun color(roleToken: String): () -> Color = semanticColorProvider(roleToken)

    /**
     * Resolves a [KthemeThemeAdapterV1.SemanticRole] to a functional getter lambda.
     */
    fun color(role: KthemeThemeAdapterV1.SemanticRole): () -> Color = semanticColorProvider(role.token)

    companion object {
        val Default: ProxyTheme by lazy {
            fromColorScheme(lightColorScheme())
        }

        fun fromColorScheme(
            colorScheme: ColorScheme,
            semanticTheme: KthemeThemeAdapterV1.SemanticTheme? = null
        ): ProxyTheme = fromProviders(
            colorSchemeProvider = { colorScheme },
            semanticThemeProvider = { semanticTheme }
        )

        fun fromProviders(
            colorSchemeProvider: () -> ColorScheme,
            semanticThemeProvider: () -> KthemeThemeAdapterV1.SemanticTheme? = { null },
            parsedSemanticColorsProvider: (() -> Map<String, Color>)? = null
        ): ProxyTheme {
            val resolveParsedMap: () -> Map<String, Color> = if (parsedSemanticColorsProvider != null) {
                parsedSemanticColorsProvider
            } else {
                var cachedTheme: KthemeThemeAdapterV1.SemanticTheme? = null
                var cachedMap: Map<String, Color> = emptyMap()
                val provider: () -> Map<String, Color> = {
                    val sem = semanticThemeProvider()
                    if (sem !== cachedTheme) {
                        cachedTheme = sem
                        cachedMap = buildParsedSemanticColorMap(sem)
                    }
                    cachedMap
                }
                provider
            }
            return ProxyTheme(
                primary = { colorSchemeProvider().primary },
                onPrimary = { colorSchemeProvider().onPrimary },
                primaryContainer = { colorSchemeProvider().primaryContainer },
                onPrimaryContainer = { colorSchemeProvider().onPrimaryContainer },
                inversePrimary = { colorSchemeProvider().inversePrimary },
                secondary = { colorSchemeProvider().secondary },
                onSecondary = { colorSchemeProvider().onSecondary },
                secondaryContainer = { colorSchemeProvider().secondaryContainer },
                onSecondaryContainer = { colorSchemeProvider().onSecondaryContainer },
                tertiary = { colorSchemeProvider().tertiary },
                onTertiary = { colorSchemeProvider().onTertiary },
                tertiaryContainer = { colorSchemeProvider().tertiaryContainer },
                onTertiaryContainer = { colorSchemeProvider().onTertiaryContainer },
                background = { colorSchemeProvider().background },
                onBackground = { colorSchemeProvider().onBackground },
                surface = { colorSchemeProvider().surface },
                onSurface = { colorSchemeProvider().onSurface },
                surfaceVariant = { colorSchemeProvider().surfaceVariant },
                onSurfaceVariant = { colorSchemeProvider().onSurfaceVariant },
                surfaceTint = { colorSchemeProvider().surfaceTint },
                surfaceContainer = { colorSchemeProvider().surfaceContainer },
                surfaceContainerHigh = { colorSchemeProvider().surfaceContainerHigh },
                surfaceContainerHighest = { colorSchemeProvider().surfaceContainerHighest },
                surfaceContainerLow = { colorSchemeProvider().surfaceContainerLow },
                surfaceContainerLowest = { colorSchemeProvider().surfaceContainerLowest },
                inverseSurface = { colorSchemeProvider().inverseSurface },
                inverseOnSurface = { colorSchemeProvider().inverseOnSurface },
                error = { colorSchemeProvider().error },
                onError = { colorSchemeProvider().onError },
                errorContainer = { colorSchemeProvider().errorContainer },
                onErrorContainer = { colorSchemeProvider().onErrorContainer },
                outline = { colorSchemeProvider().outline },
                outlineVariant = { colorSchemeProvider().outlineVariant },
                scrim = { colorSchemeProvider().scrim },
                semanticColorProvider = { roleToken ->
                    {
                        resolveParsedMap()[roleToken] ?: Color.Unspecified
                    }
                }
            )
        }
    }
}

/**
 * Snapshot-backed proxy container.
 * Maintains mutable snapshot state internally while exposing a stable, referentially-identical
 * [ProxyTheme] instance whose getter lambdas read from the mutable state.
 */
class SnapshotThemeProxy(
    initialColorScheme: ColorScheme,
    initialSemanticTheme: KthemeThemeAdapterV1.SemanticTheme? = null
) {
    var colorScheme by mutableStateOf(initialColorScheme)
    var semanticTheme by mutableStateOf<KthemeThemeAdapterV1.SemanticTheme?>(initialSemanticTheme)
    private var parsedSemanticColors by mutableStateOf(buildParsedSemanticColorMap(initialSemanticTheme))
    private var lastParsedTheme: KthemeThemeAdapterV1.SemanticTheme? = initialSemanticTheme

    val proxyTheme: ProxyTheme = ProxyTheme.fromProviders(
        colorSchemeProvider = { colorScheme },
        semanticThemeProvider = { semanticTheme },
        parsedSemanticColorsProvider = {
            val current = semanticTheme
            if (current !== lastParsedTheme) {
                lastParsedTheme = current
                parsedSemanticColors = buildParsedSemanticColorMap(current)
            }
            parsedSemanticColors
        }
    )

    fun update(
        newColorScheme: ColorScheme,
        newSemanticTheme: KthemeThemeAdapterV1.SemanticTheme? = null
    ) {
        if (colorScheme != newColorScheme) {
            colorScheme = newColorScheme
        }
        if (semanticTheme != newSemanticTheme) {
            semanticTheme = newSemanticTheme
            lastParsedTheme = newSemanticTheme
            parsedSemanticColors = buildParsedSemanticColorMap(newSemanticTheme)
        }
    }
}

/**
 * Remembers a stable [SnapshotThemeProxy] and updates its underlying snapshot state synchronously
 * so child composables receive updated theme tokens on the first pass.
 */
@Composable
fun rememberSnapshotThemeProxy(
    colorScheme: ColorScheme,
    semanticTheme: KthemeThemeAdapterV1.SemanticTheme? = null
): SnapshotThemeProxy {
    val proxy = remember { SnapshotThemeProxy(colorScheme, semanticTheme) }
    proxy.update(colorScheme, semanticTheme)
    return proxy
}

/**
 * Non-static CompositionLocal providing the active [ProxyTheme].
 */
val LocalProxyTheme = compositionLocalOf {
    ProxyTheme.Default
}

// =============================================================================
// MODIFIER CONVENTIONS (Draw and GraphicsLayer Pipelines)
// =============================================================================

/**
 * Draws with theme colors directly in the Draw phase.
 * Theme changes invalidate only drawing operations on the GPU RenderNode,
 * bypassing composition and layout passes completely.
 */
fun Modifier.drawWithTheme(
    onDraw: DrawScope.(theme: ProxyTheme) -> Unit
): Modifier = this then DrawWithThemeElement(onDraw)

/**
 * Convenience modifier to draw a solid theme color directly in the Draw phase.
 */
fun Modifier.drawWithTheme(
    color: () -> Color
): Modifier = this.drawBehind {
    drawRect(color())
}

/**
 * Convenience modifier to draw a solid theme color resolving against [ProxyTheme].
 */
fun Modifier.drawThemeColor(
    colorGetter: (ProxyTheme) -> Color
): Modifier = this then DrawThemeColorElement(colorGetter)

/**
 * Draws with theme caching inside [CacheDrawScope].
 */
fun Modifier.drawWithThemeCache(
    onBuildDrawCache: CacheDrawScope.(theme: ProxyTheme) -> DrawResult
): Modifier = this then DrawWithThemeCacheElement(onBuildDrawCache)

/**
 * Draws content with theme inside [ContentDrawScope].
 */
fun Modifier.drawWithThemeContent(
    onDraw: ContentDrawScope.(theme: ProxyTheme) -> Unit
): Modifier = this then DrawWithThemeContentElement(onDraw)

/**
 * Applies a graphics layer block with direct access to [ProxyTheme].
 */
fun Modifier.themeGraphicsLayer(
    block: GraphicsLayerScope.(theme: ProxyTheme) -> Unit
): Modifier = this then ThemeGraphicsLayerElement(block)

/**
 * Applies a dynamic GPU render node tint color filter without recomposition.
 */
fun Modifier.themeTint(
    color: () -> Color,
    blendMode: BlendMode = BlendMode.SrcIn
): Modifier = this.graphicsLayer {
    colorFilter = ColorFilter.tint(color(), blendMode)
}

/**
 * Applies a dynamic GPU render node tint color filter resolving against [ProxyTheme].
 */
fun Modifier.themeProxyTint(
    colorGetter: (ProxyTheme) -> Color,
    blendMode: BlendMode = BlendMode.SrcIn
): Modifier = this then ThemeProxyTintElement(colorGetter, blendMode)

private class DrawWithThemeElement(
    private val onDraw: DrawScope.(theme: ProxyTheme) -> Unit
) : ModifierNodeElement<DrawWithThemeNode>() {
    override fun create(): DrawWithThemeNode = DrawWithThemeNode(onDraw)

    override fun update(node: DrawWithThemeNode) {
        node.update(onDraw)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "drawWithTheme"
        properties["onDraw"] = onDraw
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DrawWithThemeElement) return false
        return onDraw == other.onDraw
    }

    override fun hashCode(): Int = onDraw.hashCode()
}

private class DrawWithThemeNode(
    private var onDraw: DrawScope.(theme: ProxyTheme) -> Unit
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    override fun ContentDrawScope.draw() {
        onDraw(currentValueOf(LocalProxyTheme))
        drawContent()
    }

    fun update(onDraw: DrawScope.(theme: ProxyTheme) -> Unit) {
        if (this.onDraw != onDraw) {
            this.onDraw = onDraw
            invalidateDraw()
        }
    }
}

private class DrawThemeColorElement(
    private val colorGetter: (ProxyTheme) -> Color
) : ModifierNodeElement<DrawThemeColorNode>() {
    override fun create(): DrawThemeColorNode = DrawThemeColorNode(colorGetter)

    override fun update(node: DrawThemeColorNode) {
        node.update(colorGetter)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "drawThemeColor"
        properties["colorGetter"] = colorGetter
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DrawThemeColorElement) return false
        return colorGetter == other.colorGetter
    }

    override fun hashCode(): Int = colorGetter.hashCode()
}

private class DrawThemeColorNode(
    private var colorGetter: (ProxyTheme) -> Color
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    override fun ContentDrawScope.draw() {
        drawRect(colorGetter(currentValueOf(LocalProxyTheme)))
        drawContent()
    }

    fun update(colorGetter: (ProxyTheme) -> Color) {
        if (this.colorGetter != colorGetter) {
            this.colorGetter = colorGetter
            invalidateDraw()
        }
    }
}

private class DrawWithThemeCacheElement(
    private val onBuildDrawCache: CacheDrawScope.(theme: ProxyTheme) -> DrawResult
) : ModifierNodeElement<DrawWithThemeCacheNode>() {
    override fun create(): DrawWithThemeCacheNode = DrawWithThemeCacheNode(onBuildDrawCache)

    override fun update(node: DrawWithThemeCacheNode) {
        node.update(onBuildDrawCache)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "drawWithThemeCache"
        properties["onBuildDrawCache"] = onBuildDrawCache
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DrawWithThemeCacheElement) return false
        return onBuildDrawCache == other.onBuildDrawCache
    }

    override fun hashCode(): Int = onBuildDrawCache.hashCode()
}

private class DrawWithThemeCacheNode(
    private var onBuildDrawCache: CacheDrawScope.(theme: ProxyTheme) -> DrawResult
) : DelegatingNode(), CompositionLocalConsumerModifierNode {
    private val cacheDrawNode = delegate(
        CacheDrawModifierNode {
            onBuildDrawCache(currentValueOf(LocalProxyTheme))
        }
    )

    fun update(onBuildDrawCache: CacheDrawScope.(theme: ProxyTheme) -> DrawResult) {
        if (this.onBuildDrawCache != onBuildDrawCache) {
            this.onBuildDrawCache = onBuildDrawCache
            cacheDrawNode.invalidateDrawCache()
        }
    }
}

private class DrawWithThemeContentElement(
    private val onDraw: ContentDrawScope.(theme: ProxyTheme) -> Unit
) : ModifierNodeElement<DrawWithThemeContentNode>() {
    override fun create(): DrawWithThemeContentNode = DrawWithThemeContentNode(onDraw)

    override fun update(node: DrawWithThemeContentNode) {
        node.update(onDraw)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "drawWithThemeContent"
        properties["onDraw"] = onDraw
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DrawWithThemeContentElement) return false
        return onDraw == other.onDraw
    }

    override fun hashCode(): Int = onDraw.hashCode()
}

private class DrawWithThemeContentNode(
    private var onDraw: ContentDrawScope.(theme: ProxyTheme) -> Unit
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    override fun ContentDrawScope.draw() {
        onDraw(currentValueOf(LocalProxyTheme))
    }

    fun update(onDraw: ContentDrawScope.(theme: ProxyTheme) -> Unit) {
        if (this.onDraw != onDraw) {
            this.onDraw = onDraw
            invalidateDraw()
        }
    }
}

private class ThemeGraphicsLayerElement(
    private val block: GraphicsLayerScope.(theme: ProxyTheme) -> Unit
) : ModifierNodeElement<ThemeGraphicsLayerNode>() {
    override fun create(): ThemeGraphicsLayerNode = ThemeGraphicsLayerNode(block)

    override fun update(node: ThemeGraphicsLayerNode) {
        node.update(block)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "themeGraphicsLayer"
        properties["block"] = block
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ThemeGraphicsLayerElement) return false
        return block == other.block
    }

    override fun hashCode(): Int = block.hashCode()
}

private class ThemeGraphicsLayerNode(
    private var block: GraphicsLayerScope.(theme: ProxyTheme) -> Unit
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    override val shouldAutoInvalidate: Boolean = false

    private val layerBlock: GraphicsLayerScope.() -> Unit = {
        block(currentValueOf(LocalProxyTheme))
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, layerBlock = layerBlock)
        }
    }

    fun update(block: GraphicsLayerScope.(theme: ProxyTheme) -> Unit) {
        if (this.block != block) {
            this.block = block
            invalidatePlacement()
        }
    }
}

private class ThemeProxyTintElement(
    private val colorGetter: (ProxyTheme) -> Color,
    private val blendMode: BlendMode
) : ModifierNodeElement<ThemeProxyTintNode>() {
    override fun create(): ThemeProxyTintNode = ThemeProxyTintNode(colorGetter, blendMode)

    override fun update(node: ThemeProxyTintNode) {
        node.update(colorGetter, blendMode)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "themeProxyTint"
        properties["colorGetter"] = colorGetter
        properties["blendMode"] = blendMode
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ThemeProxyTintElement) return false
        return colorGetter == other.colorGetter && blendMode == other.blendMode
    }

    override fun hashCode(): Int = 31 * colorGetter.hashCode() + blendMode.hashCode()
}

private class ThemeProxyTintNode(
    private var colorGetter: (ProxyTheme) -> Color,
    private var blendMode: BlendMode
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    override val shouldAutoInvalidate: Boolean = false

    private val layerBlock: GraphicsLayerScope.() -> Unit = {
        colorFilter = ColorFilter.tint(colorGetter(currentValueOf(LocalProxyTheme)), blendMode)
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, layerBlock = layerBlock)
        }
    }

    fun update(colorGetter: (ProxyTheme) -> Color, blendMode: BlendMode) {
        if (this.colorGetter != colorGetter || this.blendMode != blendMode) {
            this.colorGetter = colorGetter
            this.blendMode = blendMode
            invalidatePlacement()
        }
    }
}
