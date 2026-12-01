package com.live2d.demo.minimum;

import android.content.Context;
import android.content.res.AssetManager;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.util.Log;
import com.live2d.sdk.cubism.framework.rendering.android.CubismShaderAndroid;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Two-tier shader pre-caching system for Live2D Haru:
 * 1. Pre-GL CPU asset cache: loads all Cubism ES and sprite shader files once into memory before
 *    the GL surface initializes, eliminating repeated AssetManager reads during first draw.
 * 2. GL context program & binary cache: pre-warms CubismShaderAndroid + LAppMinimumSpriteShader
 *    onSurfaceCreated() before model load, caching linked GL program binaries (ES 3.0+) to disk.
 */
public final class Live2DShaderCache implements CubismShaderAndroid.ShaderBinaryCache {
    private static final String TAG = "Live2DShaderCache";
    private static final String SHADER_CACHE_DIR = "live2d_shader_cache_v1";
    private static final int BINARY_MAGIC = 0x4C324453; // "L2DS"
    private static final int MAX_PROGRAM_BINARY_BYTES = 2 * 1024 * 1024;
    private static final String CUBISM_SHADER_ROOT = "com/live2d/sdk/cubism/framework/shaders/standardES/";

    public static final List<String> ALL_SHADER_ASSET_PATHS = Collections.unmodifiableList(Arrays.asList(
        "Shaders/VertSprite.vert",
        "Shaders/FragSprite.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrc.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcAlphaBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcBlendTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcColorBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcCopy.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcCopyTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMask.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskBlendTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInverted.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedBlendTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedPremultipliedAlpha.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedPremultipliedAlphaBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedPremultipliedAlphaBlendTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedPremultipliedAlphaTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskInvertedTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskPremultipliedAlpha.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskPremultipliedAlphaBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskPremultipliedAlphaBlendTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskPremultipliedAlphaTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcMaskTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcPremultipliedAlpha.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcPremultipliedAlphaBlend.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcPremultipliedAlphaBlendTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcPremultipliedAlphaTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcSetupMask.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcSetupMaskTegra.frag",
        CUBISM_SHADER_ROOT + "FragShaderSrcTegra.frag",
        CUBISM_SHADER_ROOT + "VertShaderSrc.vert",
        CUBISM_SHADER_ROOT + "VertShaderSrcBlend.vert",
        CUBISM_SHADER_ROOT + "VertShaderSrcCopy.vert",
        CUBISM_SHADER_ROOT + "VertShaderSrcMasked.vert",
        CUBISM_SHADER_ROOT + "VertShaderSrcMaskedBlend.vert",
        CUBISM_SHADER_ROOT + "VertShaderSrcSetupMask.vert"
    ));

    private static final Live2DShaderCache INSTANCE = new Live2DShaderCache();

    public static Live2DShaderCache getInstance() {
        return INSTANCE;
    }

    private final ConcurrentHashMap<String, byte[]> shaderSourceCache = new ConcurrentHashMap<>();
    private final AtomicBoolean assetPreloadStarted = new AtomicBoolean(false);
    private final Object preloadLock = new Object();

    private volatile File diskCacheDir;
    private volatile String driverFingerprint = "unknown";
    private volatile boolean glShadersReady = false;
    private LAppMinimumSpriteShader cachedSpriteShader;

    private Live2DShaderCache() {}

    /**
     * Kicks off background loading of all shader source assets before GL surface creation finishes.
     */
    public void prewarmAssetSourcesAsync(final Context context) {
        if (context == null || assetPreloadStarted.get()) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        if (assetPreloadStarted.compareAndSet(false, true)) {
            Thread preloadThread = new Thread(() -> {
                try {
                    prewarmAssetSourcesSync(appCtx);
                } catch (Exception e) {
                    Log.w(TAG, "Background shader asset pre-cache interrupted", e);
                }
            }, "Live2D-ShaderPreload");
            preloadThread.setDaemon(true);
            preloadThread.start();
        }
    }

    /**
     * Ensures all shader asset files are loaded into the in-memory source cache.
     */
    public int prewarmAssetSourcesSync(final Context context) {
        if (context == null) {
            return shaderSourceCache.size();
        }
        synchronized (preloadLock) {
            AssetManager assets = context.getAssets();
            for (String path : ALL_SHADER_ASSET_PATHS) {
                if (!shaderSourceCache.containsKey(path)) {
                    byte[] bytes = readAssetUncached(assets, path);
                    if (bytes.length > 0) {
                        shaderSourceCache.put(path, bytes);
                    }
                }
            }
            return shaderSourceCache.size();
        }
    }

    /**
     * Returns cached shader asset bytes if present, or null when path is not a cached shader asset.
     */
    public byte[] getCachedShaderBytes(final String path) {
        if (path == null) {
            return null;
        }
        byte[] cached = shaderSourceCache.get(path);
        return cached != null ? Arrays.copyOf(cached, cached.length) : null;
    }

    public boolean isShaderAssetPath(final String path) {
        return path != null && (path.startsWith(CUBISM_SHADER_ROOT) || path.startsWith("Shaders/"));
    }

    /**
     * Must run on the active GL thread during onSurfaceCreated() before model creation/draw.
     */
    public boolean precacheOnGlThread(final Context context) {
        long startNs = System.nanoTime();
        if (context != null) {
            prewarmAssetSourcesSync(context);
            diskCacheDir = new File(context.getCacheDir(), SHADER_CACHE_DIR);
            if (!diskCacheDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                diskCacheDir.mkdirs();
            }
        }

        String vendor = safeGlString(GLES20.GL_VENDOR);
        String renderer = safeGlString(GLES20.GL_RENDERER);
        String version = safeGlString(GLES20.GL_VERSION);
        driverFingerprint = vendor + "|" + renderer + "|" + version;

        boolean programBinarySupported = supportsProgramBinaries(version);
        CubismShaderAndroid.setShaderBinaryCache(this, programBinarySupported);

        boolean cubismReady = CubismShaderAndroid.prewarmShaders();
        LAppMinimumSpriteShader spriteShader = getOrCreateSpriteShader();
        boolean spriteReady = spriteShader != null && spriteShader.getShaderId() != 0;

        glShadersReady = cubismReady && spriteReady;
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        Log.i(
            TAG,
            "Live2D shader pre-cache completed in " + elapsedMs + "ms"
                + " | assets=" + shaderSourceCache.size()
                + " | cubismReady=" + cubismReady
                + " | spriteReady=" + spriteReady
                + " | programBinary=" + programBinarySupported
        );
        return glShadersReady;
    }

    public synchronized LAppMinimumSpriteShader getOrCreateSpriteShader() {
        if (cachedSpriteShader == null || cachedSpriteShader.getShaderId() == 0) {
            if (cachedSpriteShader != null) {
                cachedSpriteShader.close();
            }
            cachedSpriteShader = new LAppMinimumSpriteShader();
        }
        return cachedSpriteShader;
    }

    public synchronized void onGlContextLost(boolean hasCurrentGlContext) {
        glShadersReady = false;
        if (cachedSpriteShader != null) {
            if (hasCurrentGlContext) {
                cachedSpriteShader.close();
            }
            cachedSpriteShader = null;
        }
    }

    public boolean areShadersReady() {
        return glShadersReady && CubismShaderAndroid.areCoreShadersReady();
    }

    @Override
    public CubismShaderAndroid.ProgramBinary loadProgramBinary(String vertSource, String fragSource) {
        return loadProgramBinaryFromDir(diskCacheDir, driverFingerprint, vertSource, fragSource);
    }

    @Override
    public void saveProgramBinary(String vertSource, String fragSource, int format, byte[] binary) {
        saveProgramBinaryToDir(diskCacheDir, driverFingerprint, vertSource, fragSource, format, binary);
    }

    public static CubismShaderAndroid.ProgramBinary loadProgramBinaryFromDir(
        File cacheDir,
        String fingerprint,
        String vertSource,
        String fragSource
    ) {
        if (cacheDir == null || vertSource == null || fragSource == null) {
            return null;
        }
        File file = new File(cacheDir, buildProgramKeyHash(fingerprint, vertSource, fragSource) + ".bin");
        if (!file.isFile()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            int magic = in.readInt();
            if (magic != BINARY_MAGIC) {
                return null;
            }
            int format = in.readInt();
            int len = in.readInt();
            if (len <= 0 || len > MAX_PROGRAM_BINARY_BYTES) {
                return null;
            }
            byte[] data = new byte[len];
            in.readFully(data);
            return new CubismShaderAndroid.ProgramBinary(format, data);
        } catch (IOException e) {
            Log.w(TAG, "Ignoring unreadable cached shader binary: " + file.getName());
            return null;
        }
    }

    public static void saveProgramBinaryToDir(
        File cacheDir,
        String fingerprint,
        String vertSource,
        String fragSource,
        int format,
        byte[] binary
    ) {
        if (cacheDir == null || vertSource == null || fragSource == null || binary == null || binary.length == 0) {
            return;
        }
        if (binary.length > MAX_PROGRAM_BINARY_BYTES) {
            return;
        }
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return;
        }
        String key = buildProgramKeyHash(fingerprint, vertSource, fragSource);
        File target = new File(cacheDir, key + ".bin");
        File tmp = new File(cacheDir, key + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(tmp))) {
            out.writeInt(BINARY_MAGIC);
            out.writeInt(format);
            out.writeInt(binary.length);
            out.write(binary);
            out.flush();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    public static String buildProgramKeyHash(String fingerprint, String vertSource, String fragSource) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((fingerprint == null ? "" : fingerprint).getBytes(StandardCharsets.UTF_8));
            md.update((byte) '|');
            md.update(vertSource.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '|');
            md.update(fragSource.getBytes(StandardCharsets.UTF_8));
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString((fingerprint + "|" + vertSource + "|" + fragSource).hashCode());
        }
    }

    private static boolean supportsProgramBinaries(String glVersion) {
        if (glVersion == null || !glVersion.contains("3.")) {
            return false;
        }
        try {
            int[] formats = new int[1];
            GLES20.glGetIntegerv(GLES30.GL_NUM_PROGRAM_BINARY_FORMATS, formats, 0);
            return formats[0] > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String safeGlString(int name) {
        String value = GLES20.glGetString(name);
        return value != null ? value : "";
    }

    private static byte[] readAssetUncached(AssetManager assets, String path) {
        try (InputStream is = assets.open(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IOException e) {
            Log.e(TAG, "Failed to pre-cache shader asset: " + path, e);
            return new byte[0];
        }
    }
}
