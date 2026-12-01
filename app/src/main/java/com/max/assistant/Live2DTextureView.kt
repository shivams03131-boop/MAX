package com.max.assistant

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.TextureView
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface
import javax.microedition.khronos.opengles.GL10

/**
 * Hardware-composited TextureView hosting OpenGL ES 2.0 rendering for Live2D Haru.
 * Using TextureView avoids SurfaceView's separate SurfaceSyncGroup and BLASTBufferQueue
 * buffer-size races inside Jetpack Compose layouts while supporting rounded-corner clipping.
 */
class Live2DTextureView(
    context: Context,
    private val renderer: GLSurfaceView.Renderer
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var renderThread: GLRenderThread? = null
    private val pendingEvents = ConcurrentLinkedQueue<Runnable>()
    private var paused = false

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun queueEvent(runnable: Runnable) {
        pendingEvents.add(runnable)
        renderThread?.wakeUp()
    }

    fun onResume() {
        paused = false
        renderThread?.setPaused(false)
    }

    fun onPause() {
        paused = true
        renderThread?.setPaused(true)
    }

    fun stopRendering() {
        paused = true
        stopRenderThread()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        stopRenderThread()
        renderThread = GLRenderThread(
            surfaceTexture = surface,
            initialWidth = width,
            initialHeight = height,
            initiallyPaused = paused,
            renderer = renderer,
            eventQueue = pendingEvents
        ).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.onSurfaceResized(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopRenderThread()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    override fun onDetachedFromWindow() {
        stopRenderThread()
        super.onDetachedFromWindow()
    }

    private fun stopRenderThread() {
        renderThread?.requestExitAndWait()
        renderThread = null
    }

    private class GLRenderThread(
        private val surfaceTexture: SurfaceTexture,
        initialWidth: Int,
        initialHeight: Int,
        initiallyPaused: Boolean,
        private val renderer: GLSurfaceView.Renderer,
        private val eventQueue: ConcurrentLinkedQueue<Runnable>
    ) : Thread("Live2D-GLThread") {

        private val lock = Object()
        private var shouldExit = false
        private var exited = false
        private var paused = initiallyPaused
        private var width = initialWidth
        private var height = initialHeight
        private var sizeChanged = true

        private var egl: EGL10? = null
        private var eglDisplay: EGLDisplay = EGL10.EGL_NO_DISPLAY
        private var eglConfig: EGLConfig? = null
        private var eglContext: EGLContext = EGL10.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL10.EGL_NO_SURFACE

        fun wakeUp() {
            synchronized(lock) {
                lock.notifyAll()
            }
        }

        fun setPaused(value: Boolean) {
            synchronized(lock) {
                paused = value
                lock.notifyAll()
            }
        }

        fun onSurfaceResized(w: Int, h: Int) {
            synchronized(lock) {
                if (width != w || height != h) {
                    width = w
                    height = h
                    sizeChanged = true
                    lock.notifyAll()
                }
            }
        }

        fun requestExitAndWait() {
            synchronized(lock) {
                shouldExit = true
                lock.notifyAll()
                while (!exited) {
                    try {
                        lock.wait(250)
                    } catch (_: InterruptedException) {
                        currentThread().interrupt()
                        break
                    }
                }
            }
        }

        override fun run() {
            try {
                if (!initEgl()) {
                    return
                }
                val gl = eglContext.gl as GL10

                // Commit an immediate background frame first so the surface buffer is ready right away.
                GLES20.glClearColor(0.106f, 0.082f, 0.188f, 1.0f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                egl?.eglSwapBuffers(eglDisplay, eglSurface)

                if (width > 0 && height > 0) {
                    com.live2d.demo.minimum.LAppMinimumDelegate.getInstance().setWindowSize(width, height)
                }
                renderer.onSurfaceCreated(gl, eglConfig)

                while (true) {
                    var w: Int
                    var h: Int
                    var resized: Boolean

                    synchronized(lock) {
                        while (!shouldExit && (paused || width <= 0 || height <= 0)) {
                            lock.wait(100)
                        }
                        if (shouldExit) return
                        w = width
                        h = height
                        resized = sizeChanged
                        sizeChanged = false
                    }

                    while (true) {
                        val event = eventQueue.poll() ?: break
                        event.run()
                    }

                    if (resized) {
                        renderer.onSurfaceChanged(gl, w, h)
                    }

                    val frameStartNs = System.nanoTime()
                    renderer.onDrawFrame(gl)
                    egl?.eglSwapBuffers(eglDisplay, eglSurface)
                    val elapsedMs = (System.nanoTime() - frameStartNs) / 1_000_000L
                    if (elapsedMs in 0L..14L && !shouldExit && !paused) {
                        try {
                            sleep(15L - elapsedMs)
                        } catch (_: InterruptedException) {
                            currentThread().interrupt()
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Live2D GL render thread error", t)
            } finally {
                if (eglContext !== EGL10.EGL_NO_CONTEXT) {
                    try {
                        com.live2d.demo.minimum.LAppMinimumDelegate.getInstance().onSurfaceDestroyed()
                    } catch (t: Throwable) {
                        Log.w(TAG, "Error releasing Live2D GL resources on surface exit", t)
                    }
                }
                releaseEgl()
                synchronized(lock) {
                    exited = true
                    lock.notifyAll()
                }
            }
        }

        private fun initEgl(): Boolean {
            val eglInstance = EGLContext.getEGL() as? EGL10 ?: return false
            egl = eglInstance

            eglDisplay = eglInstance.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL10.EGL_NO_DISPLAY) return false

            val version = IntArray(2)
            if (!eglInstance.eglInitialize(eglDisplay, version)) return false

            val config = chooseEglConfig(eglInstance, eglDisplay) ?: return false
            eglConfig = config

            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL10.EGL_NONE
            )
            eglContext = eglInstance.eglCreateContext(
                eglDisplay,
                config,
                EGL10.EGL_NO_CONTEXT,
                contextAttribs
            )
            if (eglContext == EGL10.EGL_NO_CONTEXT) return false

            eglSurface = eglInstance.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, null)
            if (eglSurface == EGL10.EGL_NO_SURFACE) return false

            return eglInstance.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        }

        private fun chooseEglConfig(eglInstance: EGL10, display: EGLDisplay): EGLConfig? {
            val preferred = intArrayOf(
                EGL10.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_STENCIL_SIZE, 8,
                EGL10.EGL_NONE
            )
            val fallback = intArrayOf(
                EGL10.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfig = IntArray(1)
            if (eglInstance.eglChooseConfig(display, preferred, configs, 1, numConfig) && numConfig[0] > 0) {
                return configs[0]
            }
            if (eglInstance.eglChooseConfig(display, fallback, configs, 1, numConfig) && numConfig[0] > 0) {
                return configs[0]
            }
            return null
        }

        private fun releaseEgl() {
            val eglInstance = egl ?: return
            if (eglDisplay != EGL10.EGL_NO_DISPLAY) {
                eglInstance.eglMakeCurrent(
                    eglDisplay,
                    EGL10.EGL_NO_SURFACE,
                    EGL10.EGL_NO_SURFACE,
                    EGL10.EGL_NO_CONTEXT
                )
                if (eglSurface != EGL10.EGL_NO_SURFACE) {
                    eglInstance.eglDestroySurface(eglDisplay, eglSurface)
                }
                if (eglContext != EGL10.EGL_NO_CONTEXT) {
                    eglInstance.eglDestroyContext(eglDisplay, eglContext)
                }
                eglInstance.eglTerminate(eglDisplay)
            }
            eglSurface = EGL10.EGL_NO_SURFACE
            eglContext = EGL10.EGL_NO_CONTEXT
            eglDisplay = EGL10.EGL_NO_DISPLAY
        }

        companion object {
            private const val TAG = "Live2DTextureView"
        }
    }
}
