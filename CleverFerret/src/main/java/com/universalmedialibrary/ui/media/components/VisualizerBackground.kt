package com.universalmedialibrary.ui.media.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.universalmedialibrary.ui.media.theme.MediaColors
import com.universalmedialibrary.ui.media.theme.rememberMotionAwareInfiniteFloat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val DEFAULT_VISUALIZER_BARS = 64
private const val SPECTRUM_MAX_BARS = 32
private const val PARTICLE_COUNT = 100
private const val PARTICLE_SEED = 42
private const val IDLE_AMPLITUDE = 0.1f
private const val SPECTRUM_HUE_SPAN = 60f
private const val SPECTRUM_HUE_START = 10f
private const val MAX_HUE_DEGREES = 360f

private class SpectrumBarBrushes(
    val barBrush: Brush,
    val glowBrush: Brush
)

private class VisualizerDrawBuffers(
    val simulatedData: FloatArray = FloatArray(DEFAULT_VISUALIZER_BARS),
    val idleData: FloatArray = FloatArray(DEFAULT_VISUALIZER_BARS) { IDLE_AMPLITUDE },
    val wavePath: Path = Path(),
    val mirrorWavePath: Path = Path(),
    val particleAnchors: FloatArray = run {
        val random = Random(PARTICLE_SEED)
        FloatArray(PARTICLE_COUNT * 2) { random.nextFloat() }
    }
)

private class VisualizerDrawCache(
    val barBrush: Brush,
    val barMirrorBrush: Brush,
    val waveBrush: Brush,
    val mirrorWaveBrush: Brush,
    val centerGlowBrush: Brush,
    val spectrumBrushes: List<SpectrumBarBrushes>
)

private fun buildSpectrumBrushes(
    barCount: Int,
    accentColor: Color
): List<SpectrumBarBrushes> {
    if (barCount <= 0) return emptyList()
    return List(barCount) { index ->
        val hue = (index.toFloat() / barCount * SPECTRUM_HUE_SPAN + SPECTRUM_HUE_START)
            .coerceIn(0f, MAX_HUE_DEGREES)
        val barColor = Color.hsv(hue, 0.8f, 0.9f)
        SpectrumBarBrushes(
            barBrush = Brush.verticalGradient(
                colors = listOf(
                    barColor.copy(alpha = 0.9f),
                    accentColor.copy(alpha = 0.5f)
                )
            ),
            glowBrush = Brush.verticalGradient(
                colors = listOf(
                    barColor.copy(alpha = 0.3f),
                    Color.Transparent
                )
            )
        )
    }
}

private fun buildVisualizerDrawCache(
    size: Size,
    accentColor: Color,
    visualizerMode: VisualizerMode,
    spectrumBarCount: Int
): VisualizerDrawCache {
    val maxBarHeight = size.height * 0.6f
    val centerY = size.height / 2f
    val glowRadius = (minOf(size.width, size.height) * 0.25f * 0.8f).coerceAtLeast(1f)
    return VisualizerDrawCache(
        barBrush = Brush.verticalGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.8f),
                accentColor.copy(alpha = 0.4f),
                accentColor.copy(alpha = 0.1f)
            ),
            startY = size.height - maxBarHeight,
            endY = size.height
        ),
        barMirrorBrush = Brush.verticalGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.2f),
                Color.Transparent
            )
        ),
        waveBrush = Brush.verticalGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.6f),
                accentColor.copy(alpha = 0.1f)
            ),
            startY = centerY,
            endY = size.height
        ),
        mirrorWaveBrush = Brush.verticalGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.1f),
                accentColor.copy(alpha = 0.4f)
            ),
            startY = 0f,
            endY = centerY
        ),
        centerGlowBrush = Brush.radialGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.3f),
                Color.Transparent
            ),
            center = Offset(size.width / 2f, centerY),
            radius = glowRadius
        ),
        spectrumBrushes = if (visualizerMode == VisualizerMode.SPECTRUM) {
            buildSpectrumBrushes(spectrumBarCount, accentColor)
        } else {
            emptyList()
        }
    )
}

private fun fillSimulatedAudioData(
    phase: Float,
    target: FloatArray
) {
    for (i in target.indices) {
        val freq = i / target.size.toFloat()
        val amplitude = (sin(phase * (1 + freq * 3)) + 1) / 2 * 0.8f +
            (sin(phase * 2 + freq * 5) + 1) / 4 * 0.2f
        target[i] = amplitude.coerceIn(0.1f, 1f)
    }
}

private data class VisualizerFrameContext(
    val visualizerMode: VisualizerMode,
    val accentColor: Color,
    val phase: Float,
    val scale: Float,
    val cache: VisualizerDrawCache,
    val buffers: VisualizerDrawBuffers
)

private fun DrawScope.drawVisualizerFrame(
    audioData: List<Float>,
    isPlaying: Boolean,
    context: VisualizerFrameContext
) {
    val sampleCount: Int
    val sampleAt: (Int) -> Float
    if (audioData.isNotEmpty()) {
        sampleCount = audioData.size
        sampleAt = { idx -> audioData[idx] }
    } else if (isPlaying) {
        fillSimulatedAudioData(context.phase, context.buffers.simulatedData)
        sampleCount = context.buffers.simulatedData.size
        sampleAt = { idx -> context.buffers.simulatedData[idx] }
    } else {
        sampleCount = context.buffers.idleData.size
        sampleAt = { idx -> context.buffers.idleData[idx] }
    }

    when (context.visualizerMode) {
        VisualizerMode.BARS -> drawBarsVisualizer(sampleCount, sampleAt, context.cache, context.scale)
        VisualizerMode.WAVES -> drawWaveVisualizer(sampleCount, sampleAt, context)
        VisualizerMode.CIRCULAR -> drawCircularVisualizer(
            sampleCount,
            sampleAt,
            context.accentColor,
            context.cache.centerGlowBrush,
            context.phase
        )
        VisualizerMode.PARTICLES -> drawParticleVisualizer(
            sampleCount,
            sampleAt,
            context.accentColor,
            context.phase,
            context.buffers.particleAnchors
        )
        VisualizerMode.SPECTRUM -> drawSpectrumVisualizer(
            sampleCount,
            sampleAt,
            context.cache.spectrumBrushes,
            context.scale
        )
    }
}

/**
 * Visualizer Background Component
 *
 * Beautiful audio visualizer that can be used as app background while:
 * - Music is playing
 * - Podcasts are playing
 * - Radio is playing
 * - Ambient sounds are playing
 *
 * Supports multiple visualization modes:
 * - Bars
 * - Waves
 * - Circular
 * - Particles
 * - Spectrum
 */
@Composable
fun VisualizerBackground(
    audioData: List<Float>, // Normalized 0-1 amplitude data from audio session
    visualizerMode: VisualizerMode = VisualizerMode.BARS,
    accentColor: Color = MediaColors.AccentPrimary,
    isPlaying: Boolean = true,
    modifier: Modifier = Modifier
) {
    // Keep animation states unread in composition so animation ticks run purely in the draw phase.
    val animatedPhaseState = rememberMotionAwareInfiniteFloat(
        initialValue = 0f,
        targetValue = 2 * PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(3000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        staticValue = 0f,
        label = "visualizer_phase"
    )

    val animatedScaleState = rememberMotionAwareInfiniteFloat(
        initialValue = 0.8f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        staticValue = 1f,
        label = "visualizer_scale"
    )

    val buffers = remember { VisualizerDrawBuffers() }
    val spectrumBarCount = if (audioData.isEmpty()) {
        SPECTRUM_MAX_BARS
    } else {
        audioData.size.coerceAtMost(SPECTRUM_MAX_BARS)
    }

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .background(MediaColors.Background)
            .drawWithCache {
                val cache = buildVisualizerDrawCache(
                    size = size,
                    accentColor = accentColor,
                    visualizerMode = visualizerMode,
                    spectrumBarCount = spectrumBarCount
                )
                onDrawBehind {
                    drawVisualizerFrame(
                        audioData = audioData,
                        isPlaying = isPlaying,
                        context = VisualizerFrameContext(
                            visualizerMode = visualizerMode,
                            accentColor = accentColor,
                            phase = animatedPhaseState.value,
                            scale = animatedScaleState.value,
                            cache = cache,
                            buffers = buffers
                        )
                    )
                }
            }
    )
}

enum class VisualizerMode {
    BARS,
    WAVES,
    CIRCULAR,
    PARTICLES,
    SPECTRUM
}

private fun DrawScope.drawBarsVisualizer(
    sampleCount: Int,
    sampleAt: (Int) -> Float,
    cache: VisualizerDrawCache,
    scale: Float
) {
    val barCount = sampleCount.coerceAtMost(DEFAULT_VISUALIZER_BARS)
    if (barCount == 0) return
    val barWidth = size.width / barCount
    val maxHeight = size.height * 0.6f
    val centerY = size.height

    for (index in 0 until barCount) {
        val amplitude = sampleAt(index)
        val barHeight = amplitude * maxHeight * scale
        val x = index * barWidth

        drawRect(
            brush = cache.barBrush,
            topLeft = Offset(x + barWidth * 0.1f, centerY - barHeight),
            size = Size(barWidth * 0.8f, barHeight)
        )

        // Mirror effect
        drawRect(
            brush = cache.barMirrorBrush,
            topLeft = Offset(x + barWidth * 0.1f, centerY),
            size = Size(barWidth * 0.8f, barHeight * 0.3f)
        )
    }
}

private fun DrawScope.drawWaveVisualizer(
    sampleCount: Int,
    sampleAt: (Int) -> Float,
    context: VisualizerFrameContext
) {
    if (sampleCount == 0) return
    val path = context.buffers.wavePath
    val mirrorPath = context.buffers.mirrorWavePath
    path.reset()
    mirrorPath.reset()
    val centerY = size.height / 2f
    val amplitude = size.height * 0.3f

    path.moveTo(0f, centerY)
    mirrorPath.moveTo(0f, centerY)

    for (index in 0 until sampleCount) {
        val value = sampleAt(index)
        val x = (index.toFloat() / sampleCount) * size.width
        val offset = sin(context.phase + index * 0.1f) * amplitude * value
        val y = centerY + offset
        val mirrorY = centerY - offset

        if (index == 0) {
            path.moveTo(x, y)
            mirrorPath.moveTo(x, mirrorY)
        } else {
            path.lineTo(x, y)
            mirrorPath.lineTo(x, mirrorY)
        }
    }

    // Complete paths for fill
    path.lineTo(size.width, centerY)
    path.lineTo(size.width, size.height)
    path.lineTo(0f, size.height)
    path.close()

    mirrorPath.lineTo(size.width, centerY)
    mirrorPath.lineTo(size.width, 0f)
    mirrorPath.lineTo(0f, 0f)
    mirrorPath.close()

    drawPath(path = path, brush = context.cache.waveBrush)
    drawPath(path = mirrorPath, brush = context.cache.mirrorWaveBrush)
}

private fun DrawScope.drawCircularVisualizer(
    sampleCount: Int,
    sampleAt: (Int) -> Float,
    accentColor: Color,
    centerGlowBrush: Brush,
    phase: Float
) {
    val barCount = sampleCount.coerceAtMost(DEFAULT_VISUALIZER_BARS)
    if (barCount == 0) return
    val centerX = size.width / 2f
    val centerY = size.height / 2f
    val baseRadius = minOf(size.width, size.height) * 0.25f
    val maxExtension = minOf(size.width, size.height) * 0.2f
    val angleStep = (2 * PI / barCount).toFloat()
    val strokePx = 3.dp.toPx()

    for (index in 0 until barCount) {
        val amplitude = sampleAt(index)
        val angle = index * angleStep + phase * 0.5f
        val extension = amplitude * maxExtension
        val cosAngle = cos(angle)
        val sinAngle = sin(angle)

        val innerX = centerX + cosAngle * baseRadius
        val innerY = centerY + sinAngle * baseRadius
        val outerX = centerX + cosAngle * (baseRadius + extension)
        val outerY = centerY + sinAngle * (baseRadius + extension)

        drawLine(
            color = accentColor.copy(alpha = 0.6f + amplitude * 0.4f),
            start = Offset(innerX, innerY),
            end = Offset(outerX, outerY),
            strokeWidth = strokePx
        )
    }

    // Center glow
    drawCircle(
        brush = centerGlowBrush,
        center = Offset(centerX, centerY)
    )
}

private fun DrawScope.drawParticleVisualizer(
    sampleCount: Int,
    sampleAt: (Int) -> Float,
    accentColor: Color,
    phase: Float,
    particleAnchors: FloatArray
) {
    if (sampleCount == 0) return
    for (i in 0 until PARTICLE_COUNT) {
        val baseX = particleAnchors[i * 2] * size.width
        val baseY = particleAnchors[i * 2 + 1] * size.height
        val amplitude = sampleAt(i % sampleCount)

        // Particle movement based on amplitude and phase
        val x = baseX + sin(phase + i * 0.1f) * 20 * amplitude
        val y = baseY + cos(phase + i * 0.1f) * 20 * amplitude
        val particleSize = (2 + amplitude * 6).dp.toPx()

        drawCircle(
            color = accentColor.copy(alpha = 0.3f + amplitude * 0.5f),
            radius = particleSize,
            center = Offset(x, y)
        )
    }
}

private fun DrawScope.drawSpectrumVisualizer(
    sampleCount: Int,
    sampleAt: (Int) -> Float,
    spectrumBrushes: List<SpectrumBarBrushes>,
    scale: Float
) {
    val barCount = minOf(sampleCount, spectrumBrushes.size)
    if (barCount == 0) return
    val barWidth = size.width / barCount
    val maxHeight = size.height * 0.7f

    for (index in 0 until barCount) {
        val amplitude = sampleAt(index)
        val barHeight = amplitude * maxHeight * scale
        val x = index * barWidth
        val brushes = spectrumBrushes[index]

        // Main bar
        drawRect(
            brush = brushes.barBrush,
            topLeft = Offset(x + 2, size.height - barHeight),
            size = Size(barWidth - 4, barHeight)
        )

        // Glow effect
        drawRect(
            brush = brushes.glowBrush,
            topLeft = Offset(x - 2, size.height - barHeight - 10),
            size = Size(barWidth + 4, barHeight + 20)
        )
    }
}

/**
 * Composable wrapper that shows visualizer when audio is playing
 */
@Composable
fun VisualizerBackgroundWrapper(
    isPlaying: Boolean,
    audioData: List<Float> = emptyList(),
    visualizerMode: VisualizerMode = VisualizerMode.BARS,
    accentColor: Color = MediaColors.AccentPrimary,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Show visualizer when playing
        if (isPlaying) {
            VisualizerBackground(
                audioData = audioData,
                visualizerMode = visualizerMode,
                accentColor = accentColor,
                isPlaying = true
            )
        } else {
            // Static background when not playing
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MediaColors.Background)
            )
        }
        
        // Content on top
        content()
    }
}
