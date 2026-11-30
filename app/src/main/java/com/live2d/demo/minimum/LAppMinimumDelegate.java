/*
 * Copyright(c) Live2D Inc. All rights reserved.
 *
 * Use of this source code is governed by the Live2D Open Software license
 * that can be found at http://live2d.com/eula/live2d-open-software-license-agreement_en.html.
 */

package com.live2d.demo.minimum;

import android.app.Activity;
import android.content.Context;
import android.opengl.GLES20;
import android.util.Log;
import com.live2d.demo.LAppDefine;
import com.live2d.sdk.cubism.framework.CubismFramework;
import com.live2d.sdk.cubism.framework.rendering.android.CubismShaderAndroid;
import java.lang.ref.WeakReference;

import static android.opengl.GLES20.*;

public class LAppMinimumDelegate {
    private static final String TAG = "LAppMinimumDelegate";

    public static LAppMinimumDelegate getInstance() {
        if (s_instance == null) {
            s_instance = new LAppMinimumDelegate();
        }
        return s_instance;
    }

    public static void releaseInstance() {
        if (s_instance != null) {
            s_instance = null;
        }
    }

    public void setContext(Context context) {
        if (context != null) {
            this.appContext = context.getApplicationContext();
        }
    }

    public void onStart(Activity activity) {
        this.activityRef = new WeakReference<>(activity);
        if (activity != null) {
            this.appContext = activity.getApplicationContext();
        }
    }

    public void onStop() {}

    public void onDestroy() {
        if (view != null) {
            view.close();
            view = null;
        }
        if (textureManager != null) {
            textureManager.releaseInvalidTextures();
            textureManager = null;
        }
        LAppMinimumLive2DManager.releaseInstance();
        CubismShaderAndroid.deleteInstance();
        CubismFramework.dispose();
        activityRef.clear();
        releaseInstance();
    }

    public void onSurfaceCreated() {
        Log.i(TAG, "GL SurfaceCreated: version=" + GLES20.glGetString(GL_VERSION) + ", renderer=" + GLES20.glGetString(GL_RENDERER));

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

        if (textureManager == null) {
            textureManager = new LAppMinimumTextureManager();
        } else {
            textureManager.releaseInvalidTextures();
        }

        if (view != null) {
            view.close();
        }
        view = new LAppMinimumView();

        LAppMinimumPal.updateTime();

        if (!CubismFramework.isInitialized()) {
            CubismFramework.initialize();
        }

        boolean hadManager = LAppMinimumLive2DManager.hasInstance();
        if (hadManager) {
            CubismShaderAndroid.getInstance().releaseInvalidShaderProgram();
            CubismShaderAndroid.deleteInstance();
        }

        LAppMinimumLive2DManager live2DManager = LAppMinimumLive2DManager.getInstance();
        LAppMinimumModel model = live2DManager.getModel(0);
        if (hadManager) {
            if (model != null && model.getModel() != null) {
                model.reloadRenderer();
            } else {
                Log.w(TAG, "Haru model was missing on surface recreation; reloading assets.");
                live2DManager.loadModel("Haru");
            }
        } else if (model == null || model.getModel() == null) {
            Log.e(TAG, "Haru Live2D model failed to initialize during onSurfaceCreated.");
        }
    }

    public void onSurfaceChanged(int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        windowWidth = width;
        windowHeight = height;

        if (view != null) {
            view.initialize();
            view.initializeSprite();
        }

        LAppMinimumLive2DManager.getInstance().setRenderTargetSize(width, height);
    }

    public void run() {
        LAppMinimumPal.updateTime();

        glClearColor(0.106f, 0.082f, 0.188f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glClearDepthf(1.0f);

        if (view != null) {
            view.render();
        }
    }

    public void onTouchBegan(float x, float y) {
        mouseX = x;
        mouseY = y;
        if (view != null) {
            isCaptured = true;
            view.onTouchesBegan(mouseX, mouseY);
        }
    }

    public void onTouchEnd(float x, float y) {
        mouseX = x;
        mouseY = y;
        if (view != null) {
            isCaptured = false;
            view.onTouchesEnded(mouseX, mouseY);
        }
    }

    public void onTouchMoved(float x, float y) {
        mouseX = x;
        mouseY = y;
        if (isCaptured && view != null) {
            view.onTouchesMoved(mouseX, mouseY);
        }
    }

    public LAppMinimumTextureManager getTextureManager() {
        return textureManager;
    }

    public LAppMinimumView getView() {
        return view;
    }

    public int getWindowWidth() {
        return windowWidth;
    }

    public int getWindowHeight() {
        return windowHeight;
    }

    public Activity getActivity() {
        return activityRef.get();
    }

    public Context getContext() {
        Activity activity = activityRef.get();
        return activity != null ? activity : appContext;
    }

    private LAppMinimumDelegate() {
        cubismOption.logFunction = new LAppMinimumPal.PrintLogFunction();
        cubismOption.loggingLevel = LAppDefine.cubismLoggingLevel;
        cubismOption.loadFileFunction = new LAppMinimumPal.LoadFileFunction();

        CubismFramework.cleanUp();
        CubismFramework.startUp(cubismOption);
    }

    private static LAppMinimumDelegate s_instance;
    private WeakReference<Activity> activityRef = new WeakReference<>(null);
    private Context appContext;
    private final CubismFramework.Option cubismOption = new CubismFramework.Option();
    private LAppMinimumTextureManager textureManager;
    private LAppMinimumView view;
    private int windowWidth;
    private int windowHeight;
    private boolean isCaptured;
    private float mouseX;
    private float mouseY;
}
