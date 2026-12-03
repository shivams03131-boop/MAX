package com.max.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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

/**
 * Displays MAX's high-resolution transparent full-body anime game character illustration
 * when Compose preview/fallback mode is active.
 *
 * Clearly serves as an ambient-animated 2D illustration preview (breathing float, state lighting,
 * and TTS voice-amplitude aura) rather than a rigged Cubism .moc3 Live2D mesh.
 */
@Composable
fun MaxAvatar(
    haruState: HaruState,
    waving: Boolean,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "max_anime_character_stage")
    val breathFloat by inf.animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_float"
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

    val liveAmp = if (haruState == HaruState.SPEAKING) {
        MaxAvatarBridge.getCurrentMouthValue().coerceIn(0f, 1f)
    } else {
        0f
    }

    val auraColor = when {
        waving || haruState == HaruState.GREETING || haruState == HaruState.HAPPY ->
            Color(0xFFE8BE5A) // Warm matte gold
        haruState == HaruState.LISTENING ->
            Color(0xFF4CD6FF) // Crisp cyan listening ring
        haruState == HaruState.SPEAKING ->
            Color(0xFFD9264E) // Luminous crimson voice pulse
        haruState == HaruState.THINKING ->
            Color(0xFF8C5EFF) // Royal violet glow
        haruState == HaruState.SAD || haruState == HaruState.ERROR ->
            Color(0xFF6B6580)
        else ->
            Color(0xFF6E44CC)
    }
    val auraAlpha = (0.28f * auraPulse) + (liveAmp * 0.25f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF140F26),
                        Color(0xFF1E163A),
                        Color(0xFF110D1F)
                    )
                )
            )
            .drawBehind {
                val center = Offset(size.width * 0.5f, size.height * 0.44f)
                val radius = size.minDimension * (0.48f + liveAmp * 0.08f)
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
            painter = painterResource(id = R.drawable.img_max_girl_fullbody),
            contentDescription = stringResource(R.string.cd_avatar_concept_portrait),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .graphicsLayer {
                    translationY = breathFloat + lift
                    val subtleScale = 1f + (liveAmp * 0.012f)
                    scaleX = subtleScale
                    scaleY = subtleScale
                }
        )
    }
}
