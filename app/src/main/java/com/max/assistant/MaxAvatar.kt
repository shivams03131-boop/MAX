package com.max.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxCyanIris
import com.max.assistant.ui.theme.MaxGardenGreen
import com.max.assistant.ui.theme.MaxPrimary
import kotlinx.coroutines.delay

/**
 * Displays MAX's transparent high-resolution anime character stage directly over the animated
 * Anime House backdrop when Compose 2D character mode or fallback/Robolectric mode is active.
 *
 * Includes breathing float, gentle head tilt/sway, periodic eye-blink micro-pulse, expression aura,
 * and TTS voice-amplitude lip-sync scaling.
 */
@Composable
fun MaxAvatar(
    haruState: HaruState,
    waving: Boolean,
    characterStyle: CharacterStyle = CharacterStyle.GOLDEN_AMBER,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "max_anime_character_stage")
    val breathFloat by inf.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_float"
    )
    val headSwayDeg by inf.animateFloat(
        initialValue = -1.1f,
        targetValue = 1.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "head_sway"
    )
    val auraPulse by inf.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "aura_pulse"
    )

    var blinking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3600L)
            blinking = true
            delay(130L)
            blinking = false
        }
    }

    val liveAmp = if (haruState == HaruState.SPEAKING) {
        MaxAvatarBridge.getCurrentMouthValue().coerceIn(0f, 1f)
    } else {
        0f
    }

    val auraColor = when {
        waving || haruState == HaruState.GREETING || haruState == HaruState.HAPPY ->
            MaxPrimary
        haruState == HaruState.LISTENING ->
            MaxCyanIris
        haruState == HaruState.SPEAKING ->
            Color(0xFFFFB300)
        haruState == HaruState.THINKING ->
            MaxGardenGreen
        haruState == HaruState.SAD || haruState == HaruState.ERROR ->
            Color(0xFF7D7890)
        else ->
            MaxPrimary.copy(alpha = 0.85f)
    }
    val auraAlpha = (0.30f * auraPulse) + (liveAmp * 0.28f)

    val drawableRes = when (characterStyle) {
        CharacterStyle.CLASSIC_SILVER -> R.drawable.img_max_girl_fullbody
        CharacterStyle.GOLDEN_AMBER,
        CharacterStyle.LIVE2D_HARU -> R.drawable.img_max_golden_girl
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val center = Offset(size.width * 0.5f, size.height * 0.44f)
                val radius = size.minDimension * (0.50f + liveAmp * 0.08f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            auraColor.copy(alpha = auraAlpha.coerceIn(0.15f, 0.65f)),
                            auraColor.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
            }
            .testTag("max_fullbody_artwork_stage"),
        contentAlignment = Alignment.Center
    ) {
        val lift = if (waving || haruState == HaruState.GREETING) -6f else 0f
        Image(
            painter = painterResource(id = drawableRes),
            contentDescription = stringResource(R.string.cd_avatar),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .graphicsLayer {
                    translationY = breathFloat + lift
                    rotationZ = if (waving) headSwayDeg * 1.8f else headSwayDeg
                    val subtleScale = 1f + (liveAmp * 0.015f)
                    scaleX = subtleScale
                    scaleY = if (blinking) subtleScale * 0.996f else subtleScale
                }
        )
    }
}
