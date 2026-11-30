package com.max.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HaruAssetsAndModelConfigTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun readAssetBytes(relativePath: String): ByteArray =
        ctx.assets.open("Haru/$relativePath").use { it.readBytes() }

    @Test
    fun `all declared Haru model3 assets exist and are non-empty`() {
        val jsonText = readAssetBytes("Haru.model3.json").decodeToString()
        val root = JSONObject(jsonText)
        val refs = root.getJSONObject("FileReferences")

        assertTrue(readAssetBytes(refs.getString("Moc")).isNotEmpty())
        assertTrue(readAssetBytes(refs.getString("Physics")).isNotEmpty())
        assertTrue(readAssetBytes(refs.getString("Pose")).isNotEmpty())
        assertTrue(readAssetBytes(refs.getString("DisplayInfo")).isNotEmpty())
        assertTrue(readAssetBytes(refs.getString("UserData")).isNotEmpty())

        val textures = refs.getJSONArray("Textures")
        assertTrue(textures.length() >= 2)
        for (i in 0 until textures.length()) {
            assertTrue(readAssetBytes(textures.getString(i)).isNotEmpty())
        }

        val expressions = refs.getJSONArray("Expressions")
        val declaredExpressionNames = mutableSetOf<String>()
        for (i in 0 until expressions.length()) {
            val exp = expressions.getJSONObject(i)
            val name = exp.getString("Name")
            val file = exp.getString("File")
            declaredExpressionNames.add(name)
            assertTrue("Missing expression $file", readAssetBytes(file).isNotEmpty())
        }

        // Verify every HaruState maps to an expression declared in Haru.model3.json
        for (state in HaruState.entries) {
            val mapped = HaruAnimationProfile.expressionFor(state)
            assertTrue("State $state mapped to missing expression $mapped", mapped in declaredExpressionNames)
        }

        val motions = refs.getJSONObject("Motions")
        val groups = listOf("Idle", "TapBody")
        for (group in groups) {
            val list = motions.getJSONArray(group)
            assertTrue("Expected motions in $group", list.length() > 0)
            for (i in 0 until list.length()) {
                val entry = list.getJSONObject(i)
                val motionFile = entry.getString("File")
                assertTrue("Missing motion $motionFile", readAssetBytes(motionFile).isNotEmpty())
                if (entry.has("Sound")) {
                    val soundFile = entry.getString("Sound")
                    assertTrue("Missing sound $soundFile", readAssetBytes(soundFile).isNotEmpty())
                }
            }
        }
    }

    @Test
    fun `Haru model3 declares EyeBlink, LipSync groups and Head, Body hit areas`() {
        val root = JSONObject(readAssetBytes("Haru.model3.json").decodeToString())
        val groups = root.getJSONArray("Groups")
        val groupNames = (0 until groups.length()).map { groups.getJSONObject(it).getString("Name") }
        assertTrue("EyeBlink" in groupNames)
        assertTrue("LipSync" in groupNames)

        val hitAreas = root.getJSONArray("HitAreas")
        val hitNames = (0 until hitAreas.length()).map { hitAreas.getJSONObject(it).getString("Name") }
        assertTrue("Head" in hitNames)
        assertTrue("Body" in hitNames)
    }

    @Test
    fun `Live2D sprite shader assets exist and are non-empty`() {
        val vert = ctx.assets.open("Shaders/VertSprite.vert").use { it.readBytes() }
        val frag = ctx.assets.open("Shaders/FragSprite.frag").use { it.readBytes() }
        assertTrue(vert.isNotEmpty())
        assertTrue(frag.isNotEmpty())
    }

    @Test
    fun `Haru textures are power-of-two RGBA PNGs suitable for OpenGL ES 2 mipmaps`() {
        val opts = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        val textures = listOf("Haru.2048/texture_00.png", "Haru.2048/texture_01.png")
        for (tex in textures) {
            ctx.assets.open("Haru/$tex").use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, opts)
            }
            assertTrue("$tex width=${opts.outWidth} must be positive power of two", opts.outWidth > 0 && (opts.outWidth and (opts.outWidth - 1)) == 0)
            assertTrue("$tex height=${opts.outHeight} must be positive power of two", opts.outHeight > 0 && (opts.outHeight and (opts.outHeight - 1)) == 0)
        }
    }

    @Test
    fun `LAppMinimumPal loads Haru model3 json using Context without Activity`() {
        val bytes = com.live2d.demo.minimum.LAppMinimumPal.loadFileAsBytes(ctx, "Haru/Haru.model3.json")
        assertTrue("Expected Haru.model3.json bytes to load with Context", bytes.isNotEmpty())
    }
}
