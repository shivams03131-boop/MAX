package com.live2d.demo.minimum;

import android.opengl.GLES20;
import android.util.Log;
import com.live2d.demo.LAppDefine;
import java.nio.charset.StandardCharsets;

/**
 * Holds OpenGL ES 2.0 sprite shader program for LAppMinimumSprite.
 */
public class LAppMinimumSpriteShader implements AutoCloseable {
    private static final String TAG = "Live2DSpriteShader";

    private static final String FALLBACK_VERT_SHADER =
        "attribute vec4 position;\n" +
        "attribute vec2 uv;\n" +
        "varying vec2 vuv;\n" +
        "void main() {\n" +
        "    gl_Position = vec4(position.xy, 0.0, 1.0);\n" +
        "    vuv = uv;\n" +
        "}\n";

    private static final String FALLBACK_FRAG_SHADER =
        "precision mediump float;\n" +
        "varying vec2 vuv;\n" +
        "uniform sampler2D texture;\n" +
        "uniform vec4 baseColor;\n" +
        "void main() {\n" +
        "    gl_FragColor = texture2D(texture, vuv) * baseColor;\n" +
        "}\n";

    public LAppMinimumSpriteShader() {
        programId = createShader();
    }

    @Override
    public void close() {
        if (programId != 0) {
            GLES20.glDeleteProgram(programId);
            programId = 0;
        }
    }

    public int getShaderId() {
        return programId;
    }

    private int createShader() {
        String vertShaderFile = LAppDefine.ResourcePath.SHADER_ROOT.getPath()
            + "/" + LAppDefine.ResourcePath.VERT_SHADER.getPath();
        String fragShaderFile = LAppDefine.ResourcePath.SHADER_ROOT.getPath()
            + "/" + LAppDefine.ResourcePath.FRAG_SHADER.getPath();

        int vertexShaderId = compileShader(vertShaderFile, GLES20.GL_VERTEX_SHADER, FALLBACK_VERT_SHADER);
        int fragmentShaderId = compileShader(fragShaderFile, GLES20.GL_FRAGMENT_SHADER, FALLBACK_FRAG_SHADER);
        if (vertexShaderId == 0 || fragmentShaderId == 0) {
            if (vertexShaderId != 0) GLES20.glDeleteShader(vertexShaderId);
            if (fragmentShaderId != 0) GLES20.glDeleteShader(fragmentShaderId);
            return 0;
        }

        int id = GLES20.glCreateProgram();
        GLES20.glAttachShader(id, vertexShaderId);
        GLES20.glAttachShader(id, fragmentShaderId);
        GLES20.glLinkProgram(id);

        int[] linkStatus = new int[1];
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, linkStatus, 0);
        GLES20.glDeleteShader(vertexShaderId);
        GLES20.glDeleteShader(fragmentShaderId);

        if (linkStatus[0] == 0) {
            Log.e(TAG, "Shader program link failed: " + GLES20.glGetProgramInfoLog(id));
            GLES20.glDeleteProgram(id);
            return 0;
        }
        return id;
    }

    private int compileShader(String fileName, int shaderType, String fallbackSource) {
        byte[] shaderBuffer = LAppMinimumPal.loadFileAsBytes(fileName);
        String source = (shaderBuffer != null && shaderBuffer.length > 0)
            ? new String(shaderBuffer, StandardCharsets.UTF_8)
            : fallbackSource;

        int shaderId = GLES20.glCreateShader(shaderType);
        if (shaderId == 0) {
            Log.e(TAG, "glCreateShader returned 0 for " + fileName);
            return 0;
        }

        GLES20.glShaderSource(shaderId, source);
        GLES20.glCompileShader(shaderId);

        int[] compileStatus = new int[1];
        GLES20.glGetShaderiv(shaderId, GLES20.GL_COMPILE_STATUS, compileStatus, 0);
        if (compileStatus[0] == 0) {
            Log.e(TAG, "Shader compile failed (" + fileName + "): " + GLES20.glGetShaderInfoLog(shaderId));
            GLES20.glDeleteShader(shaderId);
            return 0;
        }
        return shaderId;
    }

    private int programId;
}
