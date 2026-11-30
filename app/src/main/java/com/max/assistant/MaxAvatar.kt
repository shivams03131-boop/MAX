package com.max.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import com.max.assistant.ui.theme.MaxCyanIris
import com.max.assistant.ui.theme.MaxPrimary

/**
 * Fallback anime-style girl drawn in Canvas: blinks, sways, expresses all HaruState moods,
 * opens mouth smoothly while speaking, and waves on greetings.
 */
@Composable
fun MaxAvatar(
    haruState: HaruState,
    waving: Boolean,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "avatar")
    val blink by inf.animateFloat(
        1f, 1f,
        infiniteRepeatable(keyframes {
            durationMillis = 3500
            1f at 0; 1f at 3250; 0.05f at 3375; 1f at 3500
        }),
        label = "blink"
    )
    val mouthPulse by inf.animateFloat(
        0.15f, 1f,
        infiniteRepeatable(tween(160, easing = LinearEasing), RepeatMode.Reverse),
        label = "mouth"
    )
    val sway by inf.animateFloat(
        -5f, 5f,
        infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "sway"
    )
    val wave by inf.animateFloat(
        -25f, 25f,
        infiniteRepeatable(tween(280), RepeatMode.Reverse),
        label = "wave"
    )

    val hair = Color(0xFF3B2A6B)
    val skin = Color(0xFFFFE0CC)
    val dress = MaxPrimary
    val iris = MaxCyanIris
    val isWaving = waving || haruState == HaruState.GREETING

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        translate(top = sway) {
            // back hair
            drawRoundRect(
                hair,
                Offset(cx - w * 0.36f, h * 0.10f),
                Size(w * 0.72f, h * 0.58f),
                CornerRadius(w * 0.3f)
            )
            // body
            drawRoundRect(
                dress,
                Offset(cx - w * 0.22f, h * 0.66f),
                Size(w * 0.44f, h * 0.34f),
                CornerRadius(w * 0.1f)
            )
            // waving arm
            if (isWaving) {
                rotate(wave, pivot = Offset(cx + w * 0.22f, h * 0.72f)) {
                    drawLine(
                        skin,
                        Offset(cx + w * 0.22f, h * 0.72f),
                        Offset(cx + w * 0.36f, h * 0.52f),
                        w * 0.05f,
                        StrokeCap.Round
                    )
                    drawCircle(skin, w * 0.045f, Offset(cx + w * 0.36f, h * 0.50f))
                }
            } else {
                drawLine(
                    skin,
                    Offset(cx + w * 0.22f, h * 0.72f),
                    Offset(cx + w * 0.27f, h * 0.90f),
                    w * 0.05f,
                    StrokeCap.Round
                )
            }
            // face
            drawOval(skin, Offset(cx - w * 0.26f, h * 0.16f), Size(w * 0.52f, h * 0.50f))
            // bangs
            drawArc(
                hair,
                180f,
                180f,
                true,
                Offset(cx - w * 0.28f, h * 0.12f),
                Size(w * 0.56f, h * 0.30f)
            )
            // eyes
            val ey = h * 0.42f
            val ew = w * 0.13f
            val eh = when (haruState) {
                HaruState.HAPPY -> h * 0.025f
                HaruState.LISTENING -> h * 0.115f * blink
                else -> h * 0.10f * blink
            }
            val lookX = if (haruState == HaruState.THINKING) w * 0.015f else 0f
            val lookY = when (haruState) {
                HaruState.THINKING -> -h * 0.012f
                HaruState.SAD, HaruState.ERROR -> h * 0.01f
                else -> 0f
            }
            for (side in listOf(-1f, 1f)) {
                val ex = cx + side * w * 0.12f
                if (haruState == HaruState.HAPPY) {
                    drawArc(
                        hair,
                        180f,
                        180f,
                        false,
                        Offset(ex - ew / 2, ey - h * 0.02f),
                        Size(ew, h * 0.05f),
                        style = Stroke(w * 0.012f, cap = StrokeCap.Round)
                    )
                } else {
                    drawOval(Color.White, Offset(ex - ew / 2, ey - eh / 2), Size(ew, eh))
                    drawOval(iris, Offset(ex - ew * 0.3f + lookX, ey - eh / 2 + lookY), Size(ew * 0.6f, eh))
                    drawCircle(
                        Color.White,
                        w * 0.01f * blink,
                        Offset(ex - ew * 0.1f + lookX, ey - eh * 0.2f + lookY)
                    )
                }
                drawCircle(
                    Color(0x55FF6B8B),
                    w * 0.035f,
                    Offset(ex + side * w * 0.03f, ey + h * 0.06f)
                )
            }
            // mouth
            val my = h * 0.55f
            when (haruState) {
                HaruState.SPEAKING -> {
                    val liveAmp = MaxAvatarBridge.getCurrentMouthValue()
                    val open = if (liveAmp > 0.05f) liveAmp else mouthPulse
                    val mh = h * 0.05f * open
                    drawOval(
                        Color(0xFFB8334D),
                        Offset(cx - w * 0.035f, my - mh / 2),
                        Size(w * 0.07f, mh)
                    )
                }
                HaruState.SAD, HaruState.ERROR -> {
                    drawArc(
                        Color(0xFFB8334D),
                        200f,
                        140f,
                        false,
                        Offset(cx - w * 0.04f, my),
                        Size(w * 0.08f, h * 0.03f),
                        style = Stroke(w * 0.008f, cap = StrokeCap.Round)
                    )
                }
                else -> {
                    drawArc(
                        Color(0xFFB8334D),
                        20f,
                        140f,
                        false,
                        Offset(cx - w * 0.04f, my - h * 0.015f),
                        Size(w * 0.08f, h * 0.03f),
                        style = Stroke(w * 0.008f, cap = StrokeCap.Round)
                    )
                }
            }
        }
    }
}
