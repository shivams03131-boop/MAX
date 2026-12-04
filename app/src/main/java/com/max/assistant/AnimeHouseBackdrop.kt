package com.max.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxBackground
import com.max.assistant.ui.theme.MaxCyanIris
import com.max.assistant.ui.theme.MaxGardenGreen
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import kotlin.math.PI
import kotlin.math.sin

/**
 * Full-screen animated Anime House & Garden living backdrop supporting selectable themes.
 * Animates gentle parallax camera drift, sunlit window beams, swaying curtain shimmer,
 * and floating golden/garden pollen particles without blocking touch interactions.
 */
@Composable
fun AnimeHouseBackdrop(
    theme: BackgroundTheme,
    haruState: HaruState,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "anime_house_backdrop")
    val drift by inf.animateFloat(
        initialValue = -10f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "parallax_drift"
    )
    val particlePhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sunbeam_particles"
    )
    val sunPulse by inf.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sun_pulse"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaxBackground)
            .testTag("anime_house_backdrop_${theme.name}")
    ) {
        if (theme != BackgroundTheme.AMOLED_DARK) {
            Image(
                painter = painterResource(id = R.drawable.img_anime_house_bg),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.07f
                        scaleY = 1.07f
                        translationX = drift
                        translationY = drift * 0.35f
                    }
            )
            // Scrim for Dark AMOLED + golden legibility
            val topScrim = if (theme == BackgroundTheme.TWILIGHT_GARDEN) {
                Color(0xB3090C1C)
            } else {
                Color(0x8A0B0A10)
            }
            val bottomScrim = Color(0xD907070A)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(topScrim, Color(0x66121018), bottomScrim)
                        )
                    )
            )
        }

        // Animated golden sunbeams, swaying curtain light, and floating golden particles
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (theme != BackgroundTheme.AMOLED_DARK) {
                val beamAlpha = (if (theme == BackgroundTheme.TWILIGHT_GARDEN) 0.08f else 0.14f) * sunPulse
                val swayX = sin(particlePhase * 2f * PI.toFloat()) * w * 0.03f
                val beamPath = Path().apply {
                    moveTo(w * 0.18f, 0f)
                    lineTo(w * 0.58f, 0f)
                    lineTo(w * 0.88f + swayX, h * 0.76f)
                    lineTo(w * 0.06f + swayX, h * 0.76f)
                    close()
                }
                drawPath(
                    path = beamPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFFFFE599).copy(alpha = beamAlpha),
                            Color(0xFFF5C43D).copy(alpha = beamAlpha * 0.35f),
                            Color.Transparent
                        )
                    )
                )
            }

            // Ambient golden/garden particles drifting upward
            val particleCount = if (theme == BackgroundTheme.AMOLED_DARK) 8 else 16
            for (i in 0 until particleCount) {
                val normX = ((i * 37) % 100) / 100f
                val normY = ((i * 53) % 100) / 100f
                val progress = (normY - particlePhase + 1f) % 1f
                val x = w * (normX + sin((progress * 2f + i) * PI.toFloat()) * 0.025f)
                val y = h * progress
                val radius = (2.2f + (i % 3) * 1.4f) * density
                val pColor = when {
                    haruState == HaruState.LISTENING -> MaxCyanIris
                    i % 4 == 0 -> MaxGardenGreen
                    else -> MaxPrimary
                }
                val alpha = sin(progress * PI.toFloat()).coerceIn(0f, 1f) * 0.48f
                drawCircle(
                    color = pColor.copy(alpha = alpha),
                    radius = radius,
                    center = Offset(x, y)
                )
            }
        }
    }
}

/**
 * Animated speech/listening waveform bar equalizer reacting to MAX's microphone/TTS state and live amplitude.
 */
@Composable
fun AnimatedAudioVisualizer(
    haruState: HaruState,
    amplitudeProvider: () -> Float,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "audio_visualizer")
    val wavePhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val liveAmp = amplitudeProvider().coerceIn(0f, 1f)
    val isActive = haruState == HaruState.LISTENING ||
        haruState == HaruState.SPEAKING ||
        haruState == HaruState.THINKING

    val barColor = when (haruState) {
        HaruState.LISTENING -> MaxCyanIris
        HaruState.SPEAKING -> MaxPrimary
        HaruState.THINKING -> MaxSecondary
        HaruState.ERROR -> Color(0xFFFF6E6E)
        else -> MaxPrimary.copy(alpha = 0.55f)
    }

    Row(
        modifier = modifier
            .height(22.dp)
            .testTag("audio_visualizer"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (idx in 0 until 7) {
            val base = 0.25f + (if (isActive) 0.45f else 0.1f) *
                ((sin(wavePhase + idx * 0.85f) + 1f) * 0.5f)
            val boosted = (base + if (haruState == HaruState.SPEAKING) liveAmp * 0.45f else 0f)
                .coerceIn(0.2f, 1f)
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height((20f * boosted).dp)
                    .clip(RoundedCornerShape(50))
                    .background(barColor)
            )
        }
    }
}
