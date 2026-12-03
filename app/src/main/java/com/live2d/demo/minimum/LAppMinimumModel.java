/*
 * Copyright(c) Live2D Inc. All rights reserved.
 *
 * Use of this source code is governed by the Live2D Open Software license
 * that can be found at http://live2d.com/eula/live2d-open-software-license-agreement_en.html.
 */

package com.live2d.demo.minimum;

import android.util.Log;
import com.live2d.demo.LAppDefine;
import com.max.assistant.HaruAnimationProfile;
import com.max.assistant.HaruState;
import com.max.assistant.MaxAvatarBridge;
import com.live2d.sdk.cubism.framework.CubismDefaultParameterId;
import com.live2d.sdk.cubism.framework.CubismFramework;
import com.live2d.sdk.cubism.framework.CubismModelSettingJson;
import com.live2d.sdk.cubism.framework.ICubismModelSetting;
import com.live2d.sdk.cubism.framework.effect.CubismBreath;
import com.live2d.sdk.cubism.framework.effect.CubismEyeBlink;
import com.live2d.sdk.cubism.framework.effect.CubismLook;
import com.live2d.sdk.cubism.framework.id.CubismId;
import com.live2d.sdk.cubism.framework.id.CubismIdManager;
import com.live2d.sdk.cubism.framework.math.CubismMatrix44;
import com.live2d.sdk.cubism.framework.model.CubismMoc;
import com.live2d.sdk.cubism.framework.model.CubismUserModel;
import com.live2d.sdk.cubism.framework.motion.ACubismMotion;
import com.live2d.sdk.cubism.framework.motion.CubismBreathUpdater;
import com.live2d.sdk.cubism.framework.motion.CubismExpressionMotion;
import com.live2d.sdk.cubism.framework.motion.CubismExpressionUpdater;
import com.live2d.sdk.cubism.framework.motion.CubismEyeBlinkUpdater;
import com.live2d.sdk.cubism.framework.motion.CubismLipSyncUpdater;
import com.live2d.sdk.cubism.framework.motion.CubismLookUpdater;
import com.live2d.sdk.cubism.framework.motion.CubismMotion;
import com.live2d.sdk.cubism.framework.motion.CubismPhysicsUpdater;
import com.live2d.sdk.cubism.framework.motion.CubismPoseUpdater;
import com.live2d.sdk.cubism.framework.rendering.CubismRenderer;
import com.live2d.sdk.cubism.framework.rendering.android.CubismRenderTargetAndroid;
import com.live2d.sdk.cubism.framework.rendering.android.CubismRendererAndroid;
import com.live2d.sdk.cubism.framework.utils.CubismDebug;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LAppMinimumModel extends CubismUserModel {
    private static final String TAG = "LAppMinimumModel";

    public LAppMinimumModel(String modelDirName) {
        CubismIdManager idManager = CubismFramework.getIdManager();

        idParamAngleX = idManager.getId(CubismDefaultParameterId.ParameterId.ANGLE_X.getId());
        idParamAngleY = idManager.getId(CubismDefaultParameterId.ParameterId.ANGLE_Y.getId());
        idParamAngleZ = idManager.getId(CubismDefaultParameterId.ParameterId.ANGLE_Z.getId());
        idParamBodyAngleX = idManager.getId(CubismDefaultParameterId.ParameterId.BODY_ANGLE_X.getId());
        idParamEyeBallX = idManager.getId(CubismDefaultParameterId.ParameterId.EYE_BALL_X.getId());
        idParamEyeBallY = idManager.getId(CubismDefaultParameterId.ParameterId.EYE_BALL_Y.getId());
        idParamMouthOpenY = idManager.getId(CubismDefaultParameterId.ParameterId.MOUTH_OPEN_Y.getId());
        idParamBreath = idManager.getId(CubismDefaultParameterId.ParameterId.BREATH.getId());

        modelHomeDirectory = modelDirName;
    }

    public void loadAssets(final String dir, final String fileName) {
        modelHomeDirectory = dir;
        String filePath = modelHomeDirectory + fileName;

        if (!setupModel(filePath) || model == null) {
            Log.e(TAG, "Failed to setup Live2D model from: " + filePath);
            return;
        }

        CubismRenderer renderer = CubismRendererAndroid.create(
            LAppMinimumDelegate.getInstance().getWindowWidth(),
            LAppMinimumDelegate.getInstance().getWindowHeight()
        );
        setupRenderer(renderer);
        setupTextures();
        isInitialized(true);
        Log.i(TAG, "Haru initialized: expressions=" + expressions.size() + ", textures=" + modelSetting.getTextureCount());
    }

    public void deleteModel() {
        delete();
        motions.clear();
        expressions.clear();
        eyeBlinkIds.clear();
        lipSyncIds.clear();
    }

    public void reloadRenderer() {
        if (model == null) {
            return;
        }
        deleteRenderer();

        CubismRenderer renderer = CubismRendererAndroid.create(
            LAppMinimumDelegate.getInstance().getWindowWidth(),
            LAppMinimumDelegate.getInstance().getWindowHeight()
        );
        setupRenderer(renderer);
        setupTextures();
    }

    public void update() {
        if (model == null || modelSetting == null) {
            return;
        }

        isUpdated(false);

        final float deltaTimeSeconds = LAppMinimumPal.getDeltaTime();
        _userTimeSeconds += deltaTimeSeconds;

        motionUpdated = false;

        // Apply state transitions from MaxController / Gemini interaction
        HaruState pendingState = MaxAvatarBridge.consumePendingState();
        if (pendingState != null) {
            applyStateReaction(pendingState);
        } else if (MaxAvatarBridge.consumeWave()) {
            startFirstAvailableMotion(
                HaruAnimationProfile.INSTANCE.motionGroupsFor(HaruState.GREETING),
                LAppDefine.Priority.FORCE.getPriority()
            );
            String waveExp = HaruAnimationProfile.INSTANCE.resolveExpression(HaruState.GREETING, expressions.keySet());
            if (waveExp != null) {
                setExpression(waveExp);
            }
        }

        model.loadParameters();

        if (motionManager.isFinished()) {
            startRandomMotion(LAppDefine.MotionGroup.IDLE.getId(), LAppDefine.Priority.IDLE.getPriority());
        } else {
            motionUpdated = motionManager.updateMotion(model, deltaTimeSeconds);
        }

        model.saveParameters();

        // Subtle automated gaze & head attentiveness when not dragging manually
        if (!isUserDragging) {
            updateAutomatedGaze();
        }

        // Runs EyeBlink -> Expression -> Look -> Breath -> Physics -> LipSync -> Pose in CubismUpdateOrder
        updateScheduler.onLateUpdate(model, deltaTimeSeconds);

        model.update();
        isUpdated(true);
    }

    private int startFirstAvailableMotion(List<String> preferredGroups, int priority) {
        if (modelSetting == null || preferredGroups == null) {
            return -1;
        }
        for (String group : preferredGroups) {
            if (modelSetting.getMotionCount(group) > 0) {
                return startRandomMotion(group, priority);
            }
        }
        return -1;
    }

    private void applyStateReaction(HaruState state) {
        currentState = state;
        String expId = HaruAnimationProfile.INSTANCE.resolveExpression(state, expressions.keySet());
        if (expId != null) {
            setExpression(expId);
        }

        List<String> groups = HaruAnimationProfile.INSTANCE.motionGroupsFor(state);
        if (state == HaruState.GREETING) {
            MaxAvatarBridge.consumeWave();
            startFirstAvailableMotion(groups, LAppDefine.Priority.FORCE.getPriority());
        } else if (HaruAnimationProfile.INSTANCE.prefersBodyMotion(state)) {
            startFirstAvailableMotion(groups, LAppDefine.Priority.NORMAL.getPriority());
        } else if (state == HaruState.SPEAKING) {
            if (motionManager.getCurrentPriority() <= LAppDefine.Priority.IDLE.getPriority()) {
                startFirstAvailableMotion(groups, LAppDefine.Priority.NORMAL.getPriority());
            }
        } else if (state == HaruState.IDLE) {
            if (motionManager.getCurrentPriority() < LAppDefine.Priority.FORCE.getPriority()) {
                startRandomMotion(LAppDefine.MotionGroup.IDLE.getId(), LAppDefine.Priority.IDLE.getPriority());
            }
        }
    }

    private void updateAutomatedGaze() {
        switch (currentState) {
            case LISTENING:
                setDragging(0.0f, 0.12f);
                break;
            case THINKING:
                setDragging(0.32f, 0.35f);
                break;
            case SAD:
            case ERROR:
                setDragging(0.0f, -0.25f);
                break;
            case SPEAKING:
            case HAPPY:
            case GREETING:
                setDragging(0.05f * (float) Math.sin(_userTimeSeconds * 0.9), 0.06f);
                break;
            case IDLE:
            default:
                setDragging(0.08f * (float) Math.sin(_userTimeSeconds * 0.45), 0.04f * (float) Math.cos(_userTimeSeconds * 0.35));
                break;
        }
    }

    public void setUserDragging(boolean dragging) {
        this.isUserDragging = dragging;
    }

    public void setExpression(final String expressionId) {
        if (expressionId == null || expressionManager == null) {
            return;
        }
        ACubismMotion motion = expressions.get(expressionId);
        if (motion != null) {
            expressionManager.startMotion(motion);
        }
    }

    public void setRandomExpression() {
        if (expressions.isEmpty()) {
            return;
        }
        int number = (int) (Math.random() * expressions.size());
        int index = 0;
        for (String key : expressions.keySet()) {
            if (index == number) {
                setExpression(key);
                return;
            }
            index++;
        }
    }

    public int startRandomMotion(final String group, int priority) {
        if (modelSetting == null) {
            return -1;
        }
        int count = modelSetting.getMotionCount(group);
        if (count <= 0) {
            return -1;
        }
        int number = (int) (Math.random() * count);
        return startMotion(group, number, priority);
    }

    public int startMotion(final String group, int number, int priority) {
        if (modelSetting == null) {
            return -1;
        }
        if (priority == LAppDefine.Priority.FORCE.getPriority()) {
            motionManager.setReservationPriority(priority);
        } else if (!motionManager.reserveMotion(priority)) {
            if (LAppDefine.DEBUG_LOG_ENABLE) {
                CubismFramework.coreLogFunction("[APP] cannot start motion.");
            }
            return -1;
        }

        final String fileName = modelSetting.getMotionFileName(group, number);
        String name = group + "_" + number;

        CubismMotion motion = (CubismMotion) motions.get(name);
        if (motion == null && fileName != null && !fileName.isEmpty()) {
            String path = modelHomeDirectory + fileName;
            byte[] buffer = LAppMinimumPal.loadFileAsBytes(path);
            if (buffer.length > 0) {
                CubismMotion tmpMotion = loadMotion(buffer);
                if (tmpMotion != null) {
                    motion = tmpMotion;
                    float fadeInTime = modelSetting.getMotionFadeInTimeValue(group, number);
                    if (fadeInTime != -1.0f) {
                        motion.setFadeInTime(fadeInTime);
                    }
                    float fadeOutTime = modelSetting.getMotionFadeOutTimeValue(group, number);
                    if (fadeOutTime != -1.0f) {
                        motion.setFadeOutTime(fadeOutTime);
                    }
                    motion.setEffectIds(eyeBlinkIds, lipSyncIds);
                    motions.put(name, motion);
                }
            }
        }

        if (motion == null) {
            return -1;
        }

        if (LAppDefine.DEBUG_LOG_ENABLE) {
            CubismFramework.coreLogFunction("[APP] start motion: " + name);
        }

        return motionManager.startMotionPriority(motion, priority);
    }

    public boolean hitTest(final String hitAreaName, float x, float y) {
        if (modelSetting == null || model == null || opacity < 1.0f) {
            return false;
        }
        final int count = modelSetting.getHitAreasCount();
        for (int i = 0; i < count; i++) {
            if (modelSetting.getHitAreaName(i).equals(hitAreaName)) {
                final CubismId drawId = modelSetting.getHitAreaId(i);
                return isHit(drawId, x, y);
            }
        }
        return false;
    }

    public void hitTestAndReact(float x, float y) {
        if (hitTest(LAppDefine.HitAreaName.HEAD.getId(), x, y)) {
            setRandomExpression();
        } else if (hitTest(LAppDefine.HitAreaName.BODY.getId(), x, y)) {
            startRandomMotion(LAppDefine.MotionGroup.TAP_BODY.getId(), LAppDefine.Priority.NORMAL.getPriority());
        }
    }

    public void draw(CubismMatrix44 matrix) {
        if (model == null || getRenderer() == null) {
            return;
        }

        CubismMatrix44.multiply(
            modelMatrix.getArray(),
            matrix.getArray(),
            matrix.getArray()
        );

        this.<CubismRendererAndroid>getRenderer().setMvpMatrix(matrix);
        this.<CubismRendererAndroid>getRenderer().drawModel();
    }

    public CubismRenderTargetAndroid getRenderingBuffer() {
        return renderingBuffer;
    }

    private boolean setupModel(String model3JsonPath) {
        byte[] model3Json = LAppMinimumPal.loadFileAsBytes(model3JsonPath);
        if (model3Json.length == 0) {
            Log.e(TAG, "Empty or missing model3.json at " + model3JsonPath);
            return false;
        }

        CubismModelSettingJson setting = new CubismModelSettingJson(model3Json);
        if (setting.getJson() == null) {
            Log.e(TAG, "Failed to parse model3.json at " + model3JsonPath);
            return false;
        }
        this.modelSetting = setting;

        // Load Cubism Model (.moc3)
        String mocFile = this.modelSetting.getModelFileName();
        if (mocFile != null && !mocFile.isEmpty()) {
            byte[] buffer = LAppMinimumPal.loadFileAsBytes(modelHomeDirectory + mocFile);
            if (buffer.length == 0) {
                Log.e(TAG, "Missing moc3 file: " + mocFile);
                return false;
            }
            loadModel(buffer, LAppDefine.MOC_CONSISTENCY_VALIDATION_ENABLE);
        } else {
            Log.e(TAG, "No moc3 filename declared in " + model3JsonPath);
        }
        if (model == null) {
            Log.e(TAG, "CubismUserModel.loadModel produced null model for " + mocFile);
            return false;
        }

        // Collect EyeBlink and LipSync parameter IDs from Haru.model3.json BEFORE loading motions
        eyeBlinkIds.clear();
        for (int i = 0; i < this.modelSetting.getEyeBlinkParameterCount(); i++) {
            CubismId id = this.modelSetting.getEyeBlinkParameterId(i);
            if (id != null) {
                eyeBlinkIds.add(id);
            }
        }
        lipSyncIds.clear();
        for (int i = 0; i < this.modelSetting.getLipSyncParameterCount(); i++) {
            CubismId id = this.modelSetting.getLipSyncParameterId(i);
            if (id != null) {
                lipSyncIds.add(id);
            }
        }
        if (lipSyncIds.isEmpty()) {
            lipSyncIds.add(idParamMouthOpenY);
        }

        // EyeBlink
        if (!eyeBlinkIds.isEmpty()) {
            eyeBlink = CubismEyeBlink.create(this.modelSetting);
            eyeBlink.setBlinkingInterval(3.5f);
            eyeBlink.setBlinkingSettings(0.1f, 0.05f, 0.15f);
            updateScheduler.addUpdatableList(new CubismEyeBlinkUpdater(() -> false, eyeBlink));
        }

        // Expressions (.exp3.json)
        if (this.modelSetting.getExpressionCount() > 0) {
            final int count = this.modelSetting.getExpressionCount();
            for (int i = 0; i < count; i++) {
                String name = this.modelSetting.getExpressionName(i);
                String path = this.modelSetting.getExpressionFileName(i);
                byte[] buffer = LAppMinimumPal.loadFileAsBytes(modelHomeDirectory + path);
                if (buffer.length > 0) {
                    CubismExpressionMotion motion = loadExpression(buffer);
                    if (motion != null) {
                        expressions.put(name, motion);
                    }
                }
            }
            updateScheduler.addUpdatableList(new CubismExpressionUpdater(expressionManager));
            String initialExp = HaruAnimationProfile.INSTANCE.resolveExpression(HaruState.IDLE, expressions.keySet());
            if (initialExp != null) {
                setExpression(initialExp);
            }
        }

        // Pose (.pose3.json)
        String posePath = this.modelSetting.getPoseFileName();
        if (posePath != null && !posePath.isEmpty()) {
            byte[] buffer = LAppMinimumPal.loadFileAsBytes(modelHomeDirectory + posePath);
            if (buffer.length > 0) {
                loadPose(buffer);
            }
            if (pose != null) {
                updateScheduler.addUpdatableList(new CubismPoseUpdater(pose));
            }
        }

        // Physics (.physics3.json)
        String physicsPath = this.modelSetting.getPhysicsFileName();
        if (physicsPath != null && !physicsPath.isEmpty()) {
            byte[] buffer = LAppMinimumPal.loadFileAsBytes(modelHomeDirectory + physicsPath);
            if (buffer.length > 0) {
                loadPhysics(buffer);
            }
            if (physics != null) {
                updateScheduler.addUpdatableList(new CubismPhysicsUpdater(physics));
            }
        }

        // UserData (.userdata3.json)
        String userDataPath = this.modelSetting.getUserDataFile();
        if (userDataPath != null && !userDataPath.isEmpty()) {
            byte[] buffer = LAppMinimumPal.loadFileAsBytes(modelHomeDirectory + userDataPath);
            if (buffer.length > 0) {
                loadUserData(buffer);
            }
        }

        // Breathing (natural head, body, and chest breath cycle)
        breath = CubismBreath.create();
        List<CubismBreath.BreathParameterData> breathParameters = new ArrayList<>();
        breathParameters.add(new CubismBreath.BreathParameterData(idParamAngleX, 0.0f, 15.0f, 6.5345f, 0.5f));
        breathParameters.add(new CubismBreath.BreathParameterData(idParamAngleY, 0.0f, 8.0f, 3.5345f, 0.5f));
        breathParameters.add(new CubismBreath.BreathParameterData(idParamAngleZ, 0.0f, 10.0f, 5.5345f, 0.5f));
        breathParameters.add(new CubismBreath.BreathParameterData(idParamBodyAngleX, 0.0f, 4.0f, 15.5345f, 0.5f));
        breathParameters.add(new CubismBreath.BreathParameterData(idParamBreath, 0.5f, 0.5f, 3.2345f, 1.0f));
        breath.setParameters(breathParameters);
        updateScheduler.addUpdatableList(new CubismBreathUpdater(breath));

        // Look (head + eye tracking)
        look = CubismLook.create();
        List<CubismLook.LookParameterData> lookParameters = new ArrayList<>();
        lookParameters.add(new CubismLook.LookParameterData(idParamAngleX, 30.0f));
        lookParameters.add(new CubismLook.LookParameterData(idParamAngleY, 0.0f, 30.0f));
        lookParameters.add(new CubismLook.LookParameterData(idParamAngleZ, 0.0f, 0.0f, -30.0f));
        lookParameters.add(new CubismLook.LookParameterData(idParamBodyAngleX, 10.0f));
        lookParameters.add(new CubismLook.LookParameterData(idParamEyeBallX, 1.0f));
        lookParameters.add(new CubismLook.LookParameterData(idParamEyeBallY, 0.0f, 1.0f));
        look.setParameters(lookParameters);
        updateScheduler.addUpdatableList(new CubismLookUpdater(look, dragManager));

        // Real-time TTS LipSync updater
        updateScheduler.addUpdatableList(new CubismLipSyncUpdater(lipSyncIds, MaxAvatarBridge.getLipSyncProvider()));

        updateScheduler.sortUpdatableList();

        // Layout
        Map<String, Float> layout = new HashMap<>();
        if (this.modelSetting.getLayoutMap(layout)) {
            modelMatrix.setupFromLayout(layout);
        }

        model.saveParameters();

        // Preload Idle motions up front; interaction motions (TapBody) lazy-load on first use
        preLoadMotionGroup(LAppDefine.MotionGroup.IDLE.getId());

        motionManager.stopAllMotions();
        return true;
    }

    private void preLoadMotionGroup(final String group) {
        final int count = modelSetting.getMotionCount(group);
        for (int i = 0; i < count; i++) {
            String name = group + "_" + i;
            String path = modelSetting.getMotionFileName(group, i);
            if (path != null && !path.isEmpty()) {
                String modelPath = modelHomeDirectory + path;
                byte[] buffer = LAppMinimumPal.loadFileAsBytes(modelPath);
                if (buffer.length == 0) {
                    continue;
                }
                CubismMotion motion = loadMotion(buffer, LAppDefine.MOTION_CONSISTENCY_VALIDATION_ENABLE);
                if (motion == null) {
                    continue;
                }
                final float fadeInTime = modelSetting.getMotionFadeInTimeValue(group, i);
                if (fadeInTime != -1.0f) {
                    motion.setFadeInTime(fadeInTime);
                }
                final float fadeOutTime = modelSetting.getMotionFadeOutTimeValue(group, i);
                if (fadeOutTime != -1.0f) {
                    motion.setFadeOutTime(fadeOutTime);
                }
                motion.setEffectIds(eyeBlinkIds, lipSyncIds);
                motions.put(name, motion);
            }
        }
    }

    private void setupTextures() {
        LAppMinimumTextureManager textureManager = LAppMinimumDelegate.getInstance().getTextureManager();
        if (textureManager == null || getRenderer() == null) {
            Log.e(TAG, "Cannot setup textures: textureManager=" + textureManager + ", renderer=" + getRenderer());
            return;
        }
        int loadedCount = 0;
        for (int modelTextureNumber = 0; modelTextureNumber < modelSetting.getTextureCount(); modelTextureNumber++) {
            String textureFile = modelSetting.getTextureFileName(modelTextureNumber);
            if (textureFile == null || textureFile.isEmpty()) {
                Log.w(TAG, "Empty texture filename at index " + modelTextureNumber);
                continue;
            }
            String texturePath = modelHomeDirectory + textureFile;
            LAppMinimumTextureManager.TextureInfo texture = textureManager.createTextureFromPngFile(texturePath);
            if (texture == null || texture.id == 0) {
                Log.e(TAG, "Skipping missing/invalid texture: " + texturePath);
                continue;
            }
            ((CubismRendererAndroid) getRenderer()).bindTexture(modelTextureNumber, texture.id);
            ((CubismRendererAndroid) getRenderer()).isPremultipliedAlpha(LAppDefine.PREMULTIPLIED_ALPHA_ENABLE);
            loadedCount++;
        }
        if (loadedCount == 0) {
            Log.e(TAG, "Zero textures bound for Haru! Check Haru.2048 assets and OpenGL context.");
        }
    }

    private ICubismModelSetting modelSetting;
    private String modelHomeDirectory;
    private float _userTimeSeconds;
    private volatile boolean isUserDragging = false;
    private HaruState currentState = HaruState.IDLE;

    private final List<CubismId> eyeBlinkIds = new ArrayList<>();
    private final List<CubismId> lipSyncIds = new ArrayList<>();
    private final Map<String, ACubismMotion> motions = new HashMap<>();
    private final Map<String, ACubismMotion> expressions = new HashMap<>();

    private final CubismId idParamAngleX;
    private final CubismId idParamAngleY;
    private final CubismId idParamAngleZ;
    private final CubismId idParamBodyAngleX;
    private final CubismId idParamEyeBallX;
    private final CubismId idParamEyeBallY;
    private final CubismId idParamMouthOpenY;
    private final CubismId idParamBreath;
    private boolean motionUpdated;

    private final CubismRenderTargetAndroid renderingBuffer = new CubismRenderTargetAndroid();
}
