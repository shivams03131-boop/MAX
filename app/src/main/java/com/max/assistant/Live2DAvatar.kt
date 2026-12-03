package com.max.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import com.live2d.demo.minimum.GLRendererMinimum
import com.live2d.demo.minimum.LAppMinimumDelegate

/**
 * Keeps a single Live2DTextureView handle so the Activity can forward onResume / onPause
 * and touch interactions safely without recreating multiple renderer instances.
 */
object Live2DHost {
    var view: Live2DTextureView? = null

    @SuppressLint("ClickableViewAccessibility")
    fun getOrCreate(ctx: Context): Live2DTextureView {
        LAppMinimumDelegate.getInstance().setContext(ctx)
        view?.let { existing ->
            if (existing.context === ctx && existing.isAttachedToWindow) {
                existing.onResume()
                return existing
            }
            existing.stopRendering()
            view = null
        }
        return Live2DTextureView(ctx, GLRendererMinimum()).apply {
            setOnTouchListener { v, event ->
                val x = event.x
                val y = event.y
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> queueEvent {
                        LAppMinimumDelegate.getInstance().onTouchBegan(x, y)
                    }
                    MotionEvent.ACTION_MOVE -> queueEvent {
                        LAppMinimumDelegate.getInstance().onTouchMoved(x, y)
                    }
                    MotionEvent.ACTION_UP -> {
                        v.performClick()
                        queueEvent {
                            LAppMinimumDelegate.getInstance().onTouchEnd(x, y)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> queueEvent {
                        LAppMinimumDelegate.getInstance().onTouchEnd(x, y)
                    }
                }
                true
            }
            view = this
        }
    }

    fun releaseIfOwner(ctx: Context) {
        view?.let { existing ->
            if (existing.context === ctx) {
                existing.stopRendering()
                view = null
            }
        }
    }
}

/** The Live2D girl (Haru). State, expressions, motions, and TTS lip-sync update through MaxAvatarBridge. */
@Composable
fun Live2DAvatar(
    haruState: HaruState,
    waving: Boolean,
    contentDescriptionText: String,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(haruState) {
        MaxAvatarBridge.setState(haruState)
    }
    LaunchedEffect(waving) {
        if (waving) MaxAvatarBridge.requestWave()
    }
    AndroidView(
        modifier = modifier.semantics { contentDescription = contentDescriptionText },
        factory = { ctx -> Live2DHost.getOrCreate(ctx) }
    )
}
