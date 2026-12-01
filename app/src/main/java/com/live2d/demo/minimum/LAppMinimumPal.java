/*
 * Copyright(c) Live2D Inc. All rights reserved.
 *
 * Use of this source code is governed by the Live2D Open Software license
 * that can be found at http://live2d.com/eula/live2d-open-software-license-agreement_en.html.
 */
package com.live2d.demo.minimum;

import android.app.Activity;
import android.content.Context;
import android.util.Log;
import com.live2d.demo.LAppDefine;
import com.live2d.sdk.cubism.core.ICubismLogger;
import com.live2d.sdk.cubism.framework.ICubismLoadFileFunction;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

public class LAppMinimumPal {
    public static class PrintLogFunction implements ICubismLogger {
        @Override
        public void print(String message) {
            Log.d(TAG, message);
        }
    }

    public static class LoadFileFunction implements ICubismLoadFileFunction {
        @Override
        public byte[] load(String path) {
            return LAppMinimumPal.loadFileAsBytes(path);
        }
    }

    public static void moveTaskToBack() {
        Activity activity = LAppMinimumDelegate.getInstance().getActivity();
        if (activity != null) {
            activity.moveTaskToBack(true);
        }
    }

    public static void updateTime() {
        s_currentFrame = getSystemNanoTime();
        if (lastNanoTime == 0.0) {
            deltaNanoTime = 0.0;
        } else {
            deltaNanoTime = s_currentFrame - lastNanoTime;
        }
        lastNanoTime = s_currentFrame;
    }

    public static byte[] loadFileAsBytes(final String path) {
        return loadFileAsBytes(LAppMinimumDelegate.getInstance().getContext(), path);
    }

    public static byte[] loadFileAsBytes(final Context context, final String path) {
        if (path == null || path.isEmpty()) {
            Log.e(TAG, "loadFileAsBytes called with empty asset path");
            return new byte[0];
        }
        byte[] cachedShader = Live2DShaderCache.getInstance().getCachedShaderBytes(path);
        if (cachedShader != null && cachedShader.length > 0) {
            return cachedShader;
        }
        if (context == null) {
            Log.e(TAG, "Failed to load asset (Context is null): " + path);
            return new byte[0];
        }
        try (InputStream fileData = context.getAssets().open(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = fileData.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IOException e) {
            Log.e(TAG, "Failed to load asset: " + path, e);
            return new byte[0];
        }
    }

    public static float getDeltaTime() {
        float dt = (float) (deltaNanoTime / 1_000_000_000.0);
        if (dt < 0.0f) return 0.0f;
        return Math.min(dt, 0.1f);
    }

    public static void printLog(String message) {
        Log.d(TAG, message);
    }

    private static long getSystemNanoTime() {
        return System.nanoTime();
    }

    private LAppMinimumPal() {}

    private static double s_currentFrame;
    private static double lastNanoTime;
    private static double deltaNanoTime;

    private static final String TAG = "[APP]";
}
