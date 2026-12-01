/*
 * Copyright(c) Live2D Inc. All rights reserved.
 *
 * Use of this source code is governed by the Live2D Open Software license
 * that can be found at http://live2d.com/eula/live2d-open-software-license-agreement_en.html.
 */

package com.live2d.demo.minimum;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;
import com.live2d.demo.LAppDefine;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class LAppMinimumTextureManager {
    private static final String TAG = "Live2DTextureManager";

    public static class TextureInfo {
        public int id;
        public int width;
        public int height;
        public String filePath;
    }

    public TextureInfo createTextureFromPngFile(String filePath) {
        for (TextureInfo textureInfo : textures) {
            if (textureInfo.filePath.equals(filePath)) {
                return textureInfo;
            }
        }

        Context context = LAppMinimumDelegate.getInstance().getContext();
        if (context == null) {
            Log.e(TAG, "Cannot load texture " + filePath + ": Context is null");
            return null;
        }

        AssetManager assetManager = context.getAssets();
        Bitmap bitmap = null;
        try (InputStream stream = assetManager.open(filePath)) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPremultiplied = LAppDefine.PREMULTIPLIED_ALPHA_ENABLE;
            options.inScaled = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        } catch (IOException e) {
            Log.e(TAG, "Missing texture file: " + filePath, e);
            return null;
        }

        if (bitmap == null) {
            Log.e(TAG, "Failed to decode texture bitmap: " + filePath);
            return null;
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        int[] textureId = new int[1];
        GLES20.glGenTextures(1, textureId, 0);
        if (textureId[0] == 0) {
            Log.e(TAG, "glGenTextures failed for " + filePath + ", glError=0x" + Integer.toHexString(GLES20.glGetError()));
            bitmap.recycle();
            return null;
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId[0]);

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);

        int glError = GLES20.glGetError();
        if (glError != GLES20.GL_NO_ERROR) {
            Log.e(TAG, "OpenGL error 0x" + Integer.toHexString(glError) + " uploading/generating mipmaps for " + filePath);
        } else {
            Log.i(TAG, "Loaded Live2D texture: " + filePath + " id=" + textureId[0] + " (" + bitmap.getWidth() + "x" + bitmap.getHeight() + ")");
        }

        TextureInfo textureInfo = new TextureInfo();
        textureInfo.filePath = filePath;
        textureInfo.width = bitmap.getWidth();
        textureInfo.height = bitmap.getHeight();
        textureInfo.id = textureId[0];
        textures.add(textureInfo);

        bitmap.recycle();
        return textureInfo;
    }

    public void releaseInvalidTextures() {
        textures.clear();
    }

    public void releaseTextures() {
        if (!textures.isEmpty()) {
            int[] ids = new int[textures.size()];
            for (int i = 0; i < textures.size(); i++) {
                ids[i] = textures.get(i).id;
            }
            GLES20.glDeleteTextures(ids.length, ids, 0);
            textures.clear();
        }
    }

    private final List<TextureInfo> textures = new ArrayList<>();
}
