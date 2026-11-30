package com.max.assistant;

import com.live2d.sdk.cubism.framework.motion.IParameterProvider;

/**
 * Thread-safe bridge between the Android UI / TTS engine and the Live2D GL thread.
 */
public final class MaxAvatarBridge {
    private static volatile boolean speaking = false;
    private static volatile boolean wavePending = false;
    private static volatile int pendingStateOrdinal = -1;
    private static volatile float targetMouthAmplitude = 0.0f;
    private static volatile long lastSpeechPulseNanos = 0L;

    // Smoothed on the GL thread by LipSyncParameterProvider
    private static float smoothedMouthValue = 0.0f;
    private static float pulsePhase = 0.0f;

    private MaxAvatarBridge() {}

    public static void setState(HaruState state) {
        if (state != null) {
            pendingStateOrdinal = state.ordinal();
            if (state == HaruState.GREETING) {
                wavePending = true;
            }
            if (state != HaruState.SPEAKING) {
                setSpeaking(false);
            }
        }
    }

    public static HaruState consumePendingState() {
        int ordinal = pendingStateOrdinal;
        if (ordinal < 0) return null;
        pendingStateOrdinal = -1;
        HaruState[] values = HaruState.values();
        if (ordinal >= 0 && ordinal < values.length) {
            return values[ordinal];
        }
        return null;
    }

    public static void setSpeaking(boolean value) {
        speaking = value;
        if (!value) {
            targetMouthAmplitude = 0.0f;
        } else if (targetMouthAmplitude <= 0.05f) {
            targetMouthAmplitude = 0.42f;
            lastSpeechPulseNanos = System.nanoTime();
        }
    }

    public static void onSpeechRange(float amplitude) {
        speaking = true;
        targetMouthAmplitude = Math.max(0.15f, Math.min(1.0f, amplitude));
        lastSpeechPulseNanos = System.nanoTime();
    }

    public static void onSpeechEnded() {
        speaking = false;
        targetMouthAmplitude = 0.0f;
    }

    public static boolean isSpeaking() {
        return speaking;
    }

    public static void requestWave() {
        wavePending = true;
    }

    /** Returns true once per requested wave. */
    public static boolean consumeWave() {
        if (wavePending) {
            wavePending = false;
            return true;
        }
        return false;
    }

    /**
     * Updates and returns the current smoothed mouth openness [0.0 .. 1.0].
     * Strictly closes smoothly to 0.0f when TTS is not speaking.
     */
    public static float updateAndGetMouthValue(float deltaTimeSeconds) {
        float dt = Math.max(0.001f, Math.min(0.1f, deltaTimeSeconds));
        float desired;
        if (!speaking) {
            desired = 0.0f;
        } else {
            pulsePhase += dt * 14.0f;
            // Subtle natural syllable modulation around the TTS range amplitude
            float ageSec = (System.nanoTime() - lastSpeechPulseNanos) / 1_000_000_000.0f;
            float base = targetMouthAmplitude;
            float syllableMod = 0.72f + 0.28f * (float) Math.sin(pulsePhase);
            if (ageSec > 0.35f) {
                // Keep subtle rhythmic movement only while TTS utterance is actively playing
                desired = Math.max(0.18f, base * syllableMod);
            } else {
                desired = Math.max(0.15f, Math.min(1.0f, base * syllableMod));
            }
        }
        float speed = speaking ? 18.0f : 22.0f;
        float alpha = Math.min(1.0f, dt * speed);
        smoothedMouthValue += (desired - smoothedMouthValue) * alpha;
        if (!speaking && smoothedMouthValue < 0.01f) {
            smoothedMouthValue = 0.0f;
        }
        return smoothedMouthValue;
    }

    /** Returns the latest smoothed mouth openness for fallback Canvas UI or tests. */
    public static float getCurrentMouthValue() {
        return smoothedMouthValue;
    }

    public static IParameterProvider getLipSyncProvider() {
        return LIP_SYNC_PROVIDER;
    }

    private static final IParameterProvider LIP_SYNC_PROVIDER = new IParameterProvider() {
        @Override
        public boolean update() {
            updateAndGetMouthValue(1.0f / 60.0f);
            return true;
        }

        @Override
        public boolean update(float deltaTimeSeconds) {
            updateAndGetMouthValue(deltaTimeSeconds);
            return true;
        }

        @Override
        public float getParameter() {
            return smoothedMouthValue;
        }
    };
}
