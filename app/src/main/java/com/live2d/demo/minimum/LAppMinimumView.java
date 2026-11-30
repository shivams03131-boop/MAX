/*
 * Copyright(c) Live2D Inc. All rights reserved.
 *
 * Use of this source code is governed by the Live2D Open Software license
 * that can be found at http://live2d.com/eula/live2d-open-software-license-agreement_en.html.
 */

package com.live2d.demo.minimum;

import com.live2d.demo.LAppDefine;
import com.live2d.demo.TouchManager;
import com.live2d.sdk.cubism.framework.math.CubismMatrix44;
import com.live2d.sdk.cubism.framework.math.CubismViewMatrix;
import com.live2d.sdk.cubism.framework.rendering.android.CubismRenderTargetAndroid;

public class LAppMinimumView implements AutoCloseable {
    public enum RenderingTarget {
        NONE,
        MODEL_FRAME_BUFFER,
        VIEW_FRAME_BUFFER
    }

    public LAppMinimumView() {
        clearColor[0] = 1.0f;
        clearColor[1] = 1.0f;
        clearColor[2] = 1.0f;
        clearColor[3] = 0.0f;
    }

    @Override
    public void close() {
        renderingBuffer.destroyRenderTarget();
        renderingSprite = null;
        if (spriteShader != null) {
            spriteShader.close();
            spriteShader = null;
        }
    }

    public void initialize() {
        int width = LAppMinimumDelegate.getInstance().getWindowWidth();
        int height = LAppMinimumDelegate.getInstance().getWindowHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        float ratio = (float) width / (float) height;
        float left = -ratio;
        float right = ratio;
        float bottom = LAppDefine.LogicalView.BOTTOM.getValue();
        float top = LAppDefine.LogicalView.TOP.getValue();

        viewMatrix.setScreenRect(left, right, bottom, top);
        viewMatrix.scale(LAppDefine.Scale.DEFAULT.getValue(), LAppDefine.Scale.DEFAULT.getValue());

        deviceToScreen.loadIdentity();
        if (width > height) {
            float screenW = Math.abs(right - left);
            deviceToScreen.scaleRelative(screenW / width, -screenW / width);
        } else {
            float screenH = Math.abs(top - bottom);
            deviceToScreen.scaleRelative(screenH / height, -screenH / height);
        }
        deviceToScreen.translateRelative(-width * 0.5f, -height * 0.5f);

        viewMatrix.setMaxScale(LAppDefine.Scale.MAX.getValue());
        viewMatrix.setMinScale(LAppDefine.Scale.MIN.getValue());

        viewMatrix.setMaxScreenRect(
            LAppDefine.LogicalView.LEFT.getValue(),
            LAppDefine.LogicalView.RIGHT.getValue(),
            LAppDefine.LogicalView.BOTTOM.getValue(),
            LAppDefine.MaxLogicalView.TOP.getValue()
        );

        if (spriteShader != null) {
            spriteShader.close();
        }
        spriteShader = new LAppMinimumSpriteShader();
    }

    public void initializeSprite() {
        int windowWidth = LAppMinimumDelegate.getInstance().getWindowWidth();
        int windowHeight = LAppMinimumDelegate.getInstance().getWindowHeight();
        if (windowWidth <= 0 || windowHeight <= 0 || spriteShader == null) {
            return;
        }

        float x = windowWidth * 0.5f;
        float y = windowHeight * 0.5f;

        if (renderingSprite == null) {
            renderingSprite = new LAppMinimumSprite(x, y, windowWidth, windowHeight, 0, spriteShader.getShaderId());
        } else {
            renderingSprite.resize(x, y, windowWidth, windowHeight);
        }
    }

    public void render() {
        int maxWidth = LAppMinimumDelegate.getInstance().getWindowWidth();
        int maxHeight = LAppMinimumDelegate.getInstance().getWindowHeight();

        LAppMinimumLive2DManager.getInstance().onUpdate();

        if (renderingTarget == RenderingTarget.MODEL_FRAME_BUFFER && renderingSprite != null) {
            final float[] uvVertex = {
                1.0f, 1.0f,
                0.0f, 1.0f,
                0.0f, 0.0f,
                1.0f, 0.0f
            };

            LAppMinimumModel model = LAppMinimumLive2DManager.getInstance().getModel(0);
            float alpha = getSpriteAlpha(2);
            renderingSprite.setColor(1.0f, 1.0f, 1.0f, alpha);

            if (model != null) {
                renderingSprite.setWindowSize(maxWidth, maxHeight);
                renderingSprite.renderImmediate(model.getRenderingBuffer().getColorBuffer()[0], uvVertex);
            }
        }
    }

    public void preModelDraw(LAppMinimumModel refModel) {
        if (renderingTarget != RenderingTarget.NONE) {
            CubismRenderTargetAndroid useTarget = (renderingTarget == RenderingTarget.VIEW_FRAME_BUFFER)
                ? renderingBuffer
                : refModel.getRenderingBuffer();

            if (!useTarget.isValid()) {
                int width = LAppMinimumDelegate.getInstance().getWindowWidth();
                int height = LAppMinimumDelegate.getInstance().getWindowHeight();
                useTarget.createRenderTarget(width, height, null);
            }
            useTarget.beginDraw();
            useTarget.clear(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
        }
    }

    public void postModelDraw(LAppMinimumModel refModel) {
        if (renderingTarget != RenderingTarget.NONE) {
            CubismRenderTargetAndroid useTarget = (renderingTarget == RenderingTarget.VIEW_FRAME_BUFFER)
                ? renderingBuffer
                : refModel.getRenderingBuffer();

            useTarget.endDraw();

            if (renderingTarget == RenderingTarget.VIEW_FRAME_BUFFER && renderingSprite != null) {
                final float[] uvVertex = {
                    1.0f, 1.0f,
                    0.0f, 1.0f,
                    0.0f, 0.0f,
                    1.0f, 0.0f
                };
                renderingSprite.setColor(1.0f, 1.0f, 1.0f, getSpriteAlpha(0));

                int maxWidth = LAppMinimumDelegate.getInstance().getWindowWidth();
                int maxHeight = LAppMinimumDelegate.getInstance().getWindowHeight();

                renderingSprite.setWindowSize(maxWidth, maxHeight);
                renderingSprite.renderImmediate(useTarget.getColorBuffer()[0], uvVertex);
            }
        }
    }

    public void switchRenderingTarget(RenderingTarget targetType) {
        renderingTarget = targetType;
    }

    public void onTouchesBegan(float pointX, float pointY) {
        touchManager.touchesBegan(pointX, pointY);
        LAppMinimumModel model = LAppMinimumLive2DManager.getInstance().getModel(0);
        if (model != null) {
            model.setUserDragging(true);
        }
    }

    public void onTouchesMoved(float pointX, float pointY) {
        float viewX = transformViewX(touchManager.getLastX());
        float viewY = transformViewY(touchManager.getLastY());

        touchManager.touchesMoved(pointX, pointY);
        LAppMinimumLive2DManager.getInstance().onDrag(viewX, viewY);
    }

    public void onTouchesEnded(float pointX, float pointY) {
        LAppMinimumLive2DManager live2DManager = LAppMinimumLive2DManager.getInstance();
        live2DManager.onDrag(0.0f, 0.0f);

        LAppMinimumModel model = live2DManager.getModel(0);
        if (model != null) {
            model.setUserDragging(false);
            if (touchManager.calculateGetFlickDistance() < 40.0f) {
                float viewX = transformViewX(pointX);
                float viewY = transformViewY(pointY);
                model.hitTestAndReact(viewX, viewY);
            }
        }
    }

    public float transformViewX(float deviceX) {
        float screenX = deviceToScreen.transformX(deviceX);
        return viewMatrix.invertTransformX(screenX);
    }

    public float transformViewY(float deviceY) {
        float screenY = deviceToScreen.transformY(deviceY);
        return viewMatrix.invertTransformY(screenY);
    }

    public void setRenderingTargetClearColor(float r, float g, float b) {
        clearColor[0] = r;
        clearColor[1] = g;
        clearColor[2] = b;
    }

    public float getSpriteAlpha(int assign) {
        float alpha = 0.25f + (float) assign * 0.5f;
        if (alpha > 1.0f) alpha = 1.0f;
        if (alpha < 0.1f) alpha = 0.1f;
        return alpha;
    }

    public RenderingTarget getRenderingTarget() {
        return renderingTarget;
    }

    private final CubismMatrix44 deviceToScreen = CubismMatrix44.create();
    private final CubismViewMatrix viewMatrix = new CubismViewMatrix();
    private RenderingTarget renderingTarget = RenderingTarget.NONE;
    private final float[] clearColor = new float[4];
    private CubismRenderTargetAndroid renderingBuffer = new CubismRenderTargetAndroid();
    private LAppMinimumSprite renderingSprite;
    private final TouchManager touchManager = new TouchManager();
    private LAppMinimumSpriteShader spriteShader;
}
