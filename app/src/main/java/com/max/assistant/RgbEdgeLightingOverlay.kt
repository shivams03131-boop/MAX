package com.max.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Battery-conscious AMOLED RGB edge-light overlay drawn along the left and right edges of the screen.
 *
 * - IDLE: calm breathing drift when MAX is waiting.
 * - LISTENING: brisk flowing neon stream with energetic segmented light-lines when MAX hears the user.
 * - SPEAKING: dynamically synchronized with real-time TTS syllable amplitude via [speechAmplitudeProvider].
 * - OFF: fades out cleanly and unmounts infinite transition when disabled, paused, or in error state.
 */
@Composable
fun RgbEdgeLightingOverlay(
    settings: RgbEdgeSettings,
    haruState: HaruState,
    isUiActive: Boolean,
    speechAmplitudeProvider: () -> Float,
    modifier: Modifier = Modifier
) {
    val safeSettings = remember(settings) { settings.sanitized() }
    val mode = computeEdgeLightMode(
        enabled = safeSettings.enabled,
        isUiActive = isUiActive,
        haruState = haruState
    )

    val targetIntensity = when (mode) {
        EdgeLightMotionMode.OFF -> 0f
        EdgeLightMotionMode.IDLE -> 0.58f
        EdgeLightMotionMode.LISTENING -> 0.96f
        EdgeLightMotionMode.SPEAKING -> 1.0f
    }
    val animatedIntensity by animateFloatAsState(
        targetValue = targetIntensity,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "rgbEdgeIntensity"
    )

    if (mode == EdgeLightMotionMode.OFF && animatedIntensity <= 0.01f) {
        return
    }

    val baseCycleMs = when (mode) {
        EdgeLightMotionMode.OFF -> 5000f
        EdgeLightMotionMode.IDLE -> 4400f
        EdgeLightMotionMode.LISTENING -> 1700f
        EdgeLightMotionMode.SPEAKING -> 2200f
    }
    val effectiveDurationMs = (baseCycleMs / safeSettings.speed).roundToInt().coerceIn(800, 9000)

    val infiniteTransition = rememberInfiniteTransition(label = "rgbEdgeTransition")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = effectiveDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rgbEdgePhase"
    )

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("rgb_edge_lighting_overlay")
    ) {
        val currentAmp = if (mode == EdgeLightMotionMode.SPEAKING) {
            speechAmplitudeProvider().coerceIn(0f, 1f)
        } else {
            0f
        }
        drawEdgeLighting(
            theme = safeSettings.theme,
            mode = mode,
            brightness = safeSettings.brightness,
            thicknessDp = safeSettings.thicknessDp,
            intensity = animatedIntensity,
            phase = phase,
            speechAmplitude = currentAmp
        )
    }
}

internal fun DrawScope.drawEdgeLighting(
    theme: RgbEdgeTheme,
    mode: EdgeLightMotionMode,
    brightness: Float,
    thicknessDp: Float,
    intensity: Float,
    phase: Float,
    speechAmplitude: Float
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f || intensity <= 0.01f) return

    val baseThicknessPx = thicknessDp.dp.toPx().coerceAtLeast(1.5f)
    val breathing = 0.5f + 0.5f * sin(phase * 2f * PI.toFloat())

    val reactiveBoost = when (mode) {
        EdgeLightMotionMode.SPEAKING -> 0.28f + speechAmplitude * 0.72f
        EdgeLightMotionMode.LISTENING -> 0.48f + breathing * 0.36f
        EdgeLightMotionMode.IDLE -> 0.12f + breathing * 0.16f
        EdgeLightMotionMode.OFF -> 0f
    }

    val coreThickness = baseThicknessPx * (1f + reactiveBoost * 0.55f)
    val haloWidth = (coreThickness * 4.4f + reactiveBoost * 10.dp.toPx()).coerceAtMost(w * 0.18f)
    val masterAlpha = (brightness * intensity * (0.68f + reactiveBoost * 0.32f)).coerceIn(0f, 1f)

    val shiftedStops = buildFlowingGradientColors(theme.stops, phase)
    val leftAlphaStops = shiftedStops.map { it.copy(alpha = it.alpha * masterAlpha) }
    val rightAlphaStops = buildFlowingGradientColors(theme.stops.reversed(), phase)
        .map { it.copy(alpha = it.alpha * masterAlpha) }

    val travelOffsetY = (phase % 1f) * h
    val leftBrush = Brush.verticalGradient(
        colors = leftAlphaStops,
        startY = travelOffsetY,
        endY = travelOffsetY + h,
        tileMode = TileMode.Repeated
    )
    val rightBrush = Brush.verticalGradient(
        colors = rightAlphaStops,
        startY = h - travelOffsetY,
        endY = 2f * h - travelOffsetY,
        tileMode = TileMode.Repeated
    )

    // 1. Inward AMOLED soft glow halos (left & right edges)
    val haloLeadColor = leftAlphaStops.first().copy(alpha = (masterAlpha * 0.34f).coerceIn(0f, 0.55f))
    val haloMidColor = leftAlphaStops[leftAlphaStops.size / 2].copy(alpha = (masterAlpha * 0.14f).coerceIn(0f, 0.30f))
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(haloLeadColor, haloMidColor, Color.Transparent),
            startX = 0f,
            endX = haloWidth
        ),
        topLeft = Offset.Zero,
        size = Size(haloWidth, h)
    )

    val rightLeadColor = rightAlphaStops.first().copy(alpha = (masterAlpha * 0.34f).coerceIn(0f, 0.55f))
    val rightMidColor = rightAlphaStops[rightAlphaStops.size / 2].copy(alpha = (masterAlpha * 0.14f).coerceIn(0f, 0.30f))
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, rightMidColor, rightLeadColor),
            startX = w - haloWidth,
            endX = w
        ),
        topLeft = Offset(w - haloWidth, 0f),
        size = Size(haloWidth, h)
    )

    // 2. Thin primary neon core lines hugging left and right edges
    drawRoundRect(
        brush = leftBrush,
        topLeft = Offset(0f, 0f),
        size = Size(coreThickness, h),
        cornerRadius = CornerRadius(coreThickness / 2f, coreThickness / 2f)
    )
    drawRoundRect(
        brush = rightBrush,
        topLeft = Offset(w - coreThickness, 0f),
        size = Size(coreThickness, h),
        cornerRadius = CornerRadius(coreThickness / 2f, coreThickness / 2f)
    )

    // 3. Crisp small segmented light-line streaks traveling along left & right edges
    val segmentCount = when (mode) {
        EdgeLightMotionMode.LISTENING -> 9
        EdgeLightMotionMode.SPEAKING -> 7
        EdgeLightMotionMode.IDLE -> 5
        EdgeLightMotionMode.OFF -> 0
    }
    if (segmentCount > 0) {
        val segmentBaseLen = h * when (mode) {
            EdgeLightMotionMode.LISTENING -> 0.048f
            EdgeLightMotionMode.SPEAKING -> 0.042f + speechAmplitude * 0.038f
            else -> 0.032f
        }
        val segWidth = (coreThickness * 0.85f).coerceAtLeast(1.5f)
        val innerOffset = (coreThickness * 1.45f).coerceAtMost(haloWidth * 0.45f)

        for (i in 0 until segmentCount) {
            val fraction = i.toFloat() / segmentCount.toFloat()
            val yLeft = ((fraction + phase) % 1f) * h
            val yRight = ((1f - ((fraction + phase) % 1f)) + 1f) % 1f * h
            val segColor = shiftedStops[i % shiftedStops.size]
            val segAlpha = (masterAlpha * (0.55f + 0.45f * reactiveBoost)).coerceIn(0f, 1f)
            val segLen = segmentBaseLen * (0.75f + 0.5f * ((i % 3) / 2f))

            drawLine(
                color = segColor.copy(alpha = segAlpha),
                start = Offset(innerOffset, yLeft),
                end = Offset(innerOffset, (yLeft + segLen).coerceAtMost(h)),
                strokeWidth = segWidth,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White.copy(alpha = segAlpha * 0.52f),
                start = Offset(coreThickness * 0.5f, yLeft + segLen * 0.2f),
                end = Offset(coreThickness * 0.5f, (yLeft + segLen * 0.7f).coerceAtMost(h)),
                strokeWidth = segWidth * 0.65f,
                cap = StrokeCap.Round
            )

            val rightSegColor = rightAlphaStops[i % rightAlphaStops.size]
            drawLine(
                color = rightSegColor.copy(alpha = segAlpha),
                start = Offset(w - innerOffset, yRight),
                end = Offset(w - innerOffset, (yRight + segLen).coerceAtMost(h)),
                strokeWidth = segWidth,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White.copy(alpha = segAlpha * 0.52f),
                start = Offset(w - coreThickness * 0.5f, yRight + segLen * 0.2f),
                end = Offset(w - coreThickness * 0.5f, (yRight + segLen * 0.7f).coerceAtMost(h)),
                strokeWidth = segWidth * 0.65f,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun buildFlowingGradientColors(baseStops: List<Color>, phase: Float): List<Color> {
    if (baseStops.size < 2) return baseStops
    val n = baseStops.size
    val shift = ((phase * n) % n + n) % n
    val idx = shift.toInt() % n
    val frac = shift - shift.toInt()
    return List(n) { i ->
        val c1 = baseStops[(i + idx) % n]
        val c2 = baseStops[(i + idx + 1) % n]
        lerpColor(c1, c2, frac)
    }
}

private fun lerpColor(start: Color, end: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * f,
        green = start.green + (end.green - start.green) * f,
        blue = start.blue + (end.blue - start.blue) * f,
        alpha = start.alpha + (end.alpha - start.alpha) * f
    )
}
