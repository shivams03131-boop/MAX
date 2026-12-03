/*
 * Copyright(c) Live2D Inc. All rights reserved.
 *
 * Use of this source code is governed by the Live2D Open Software license
 * that can be found at http://live2d.com/eula/live2d-open-software-license-agreement_en.html.
 */

package com.live2d.demo.minimum;

import android.util.Log;
import com.live2d.sdk.cubism.framework.math.CubismMatrix44;
import com.live2d.sdk.cubism.framework.rendering.android.CubismOffscreenManagerAndroid;
import com.max.assistant.Live2DModelCatalog;

public class LAppMinimumLive2DManager {
    private static final String TAG = "Live2DManager";
    public static boolean hasInstance() {
        return s_instance != null;
    }

    public static LAppMinimumLive2DManager getInstance() {
        if (s_instance == null) {
            s_instance = new LAppMinimumLive2DManager();
        }
        return s_instance;
    }

    public static void releaseInstance() {
        if (s_instance != null) {
            if (s_instance.model != null) {
                s_instance.model.deleteModel();
                s_instance.model = null;
            }
            CubismOffscreenManagerAndroid.releaseInstance();
        }
        s_instance = null;
    }

    public void loadModel(String modelDirectoryName) {
        String dir = modelDirectoryName + "/";
        model = new LAppMinimumModel(dir);
        model.loadAssets(dir, modelDirectoryName + ".model3.json");
        if (model.getModel() == null) {
            Log.e(TAG, "Model load failed for directory: " + modelDirectoryName);
        }
    }

    public void onUpdate() {
        if (model == null || model.getModel() == null) {
            return;
        }
        int width = LAppMinimumDelegate.getInstance().getWindowWidth();
        int height = LAppMinimumDelegate.getInstance().getWindowHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        float aspectRatio = (float) width / (float) height;
        float displayRatio = (float) height / (float) width;

        CubismOffscreenManagerAndroid.getInstance().beginFrameProcess();

        projection.loadIdentity();

        float canvasRatio = model.getModel().getCanvasHeight() / model.getModel().getCanvasWidth();

        if (canvasRatio < displayRatio) {
            model.getModelMatrix().setWidth(2.0f);
            projection.scale(1.0f, aspectRatio);
        } else {
            model.getModelMatrix().setHeight(2.0f);
            projection.scale(1.0f / aspectRatio, 1.0f);
        }

        LAppMinimumView view = LAppMinimumDelegate.getInstance().getView();
        if (view != null) {
            view.preModelDraw(model);
        }

        model.update();
        model.draw(projection);

        if (view != null) {
            view.postModelDraw(model);
        }

        CubismOffscreenManagerAndroid.getInstance().endFrameProcess();
        CubismOffscreenManagerAndroid.getInstance().releaseStaleRenderTextures();
    }

    public void onDrag(float x, float y) {
        if (model != null) {
            model.setDragging(x, y);
        }
    }

    public LAppMinimumModel getModel(int number) {
        return model;
    }

    public void setRenderTargetSize(int width, int height) {
        if (model != null) {
            model.setRenderTargetSize(width, height);
        }
    }

    private static LAppMinimumLive2DManager s_instance;

    private LAppMinimumLive2DManager() {
        String activeDir = Live2DModelCatalog.INSTANCE.selectActiveModelDir(
            LAppMinimumDelegate.getInstance().getContext()
        );
        loadModel(activeDir);
    }

    private LAppMinimumModel model;
    private final CubismMatrix44 projection = CubismMatrix44.create();
}
