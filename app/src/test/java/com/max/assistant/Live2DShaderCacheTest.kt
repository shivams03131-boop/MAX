package com.max.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.live2d.demo.minimum.LAppMinimumPal
import com.live2d.demo.minimum.Live2DShaderCache
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Live2DShaderCacheTest {

    @Test
    fun `prewarmAssetSourcesSync caches all Cubism ES and sprite shaders and serves them via LAppMinimumPal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = Live2DShaderCache.getInstance()
        val cachedCount = cache.prewarmAssetSourcesSync(context)

        assertEquals(Live2DShaderCache.ALL_SHADER_ASSET_PATHS.size, cachedCount)
        for (path in Live2DShaderCache.ALL_SHADER_ASSET_PATHS) {
            val cached = cache.getCachedShaderBytes(path)
            assertNotNull("Missing cached bytes for shader: $path", cached)
            assertTrue("Empty cached bytes for shader: $path", cached!!.isNotEmpty())

            // Verify LAppMinimumPal returns shader bytes from cache even with null Context
            val fromPal = LAppMinimumPal.loadFileAsBytes(null, path)
            assertArrayEquals(cached, fromPal)
        }
    }

    @Test
    fun `program binary cache saves loads and rejects corrupted entries safely`() {
        val tempDir = kotlin.io.path.createTempDirectory("live2d_shader_test").toFile()
        try {
            val fingerprint = "TestVendor|TestGPU|OpenGL ES 3.2"
            val vert = "attribute vec4 a_position; void main() { gl_Position = a_position; }"
            val frag = "precision mediump float; void main() { gl_FragColor = vec4(1.0); }"
            val format = 37462
            val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)

            Live2DShaderCache.saveProgramBinaryToDir(tempDir, fingerprint, vert, frag, format, payload)
            val loaded = Live2DShaderCache.loadProgramBinaryFromDir(tempDir, fingerprint, vert, frag)
            assertNotNull(loaded)
            assertEquals(format, loaded!!.format)
            assertArrayEquals(payload, loaded.data)

            // Different GPU driver fingerprint must miss cache cleanly
            assertNull(Live2DShaderCache.loadProgramBinaryFromDir(tempDir, "OtherVendor|OtherGPU|ES 3.0", vert, frag))

            // Corrupted binary file must return null safely
            val keyHash = Live2DShaderCache.buildProgramKeyHash(fingerprint, vert, frag)
            File(tempDir, "$keyHash.bin").writeBytes(byteArrayOf(0x00, 0x01, 0x02))
            assertNull(Live2DShaderCache.loadProgramBinaryFromDir(tempDir, fingerprint, vert, frag))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
