package com.max.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Real AI Image Generation & Editing powered exclusively by Firebase AI Logic (`gemini-nano-banana-2.1`).
 * Never generates fake procedural Canvas drawings as a fallback when cloud billing/network is unavailable.
 */
object ImageGenManager {

    enum class AspectPreset(val label: String, val ratioValue: String) {
        SQUARE("1:1 Square", "1:1"),
        PORTRAIT("3:4 Portrait", "3:4"),
        LANDSCAPE("16:9 Wide", "16:9"),
        STORY("9:16 Story", "9:16")
    }

    enum class StyleTemplate(val label: String, val promptSuffix: String) {
        NONE("Custom Prompt", ""),
        ANIME_CHARACTER(
            "Anime Portrait",
            "crisp high-detail anime illustration, warm golden hour lighting, studio cel shading"
        ),
        ANIME_ROOM(
            "Anime Living Room",
            "cozy anime architectural interior, warm sunlight streaming through garden windows, golden atmosphere"
        ),
        SOCIAL_POSTER(
            "Social Poster",
            "clean modern social media promotional visual, sharp typography layout space, dark obsidian and warm gold accents"
        ),
        PRODUCT_SHOT(
            "Product Studio",
            "commercial product photography, dramatic warm amber rim lighting, obsidian studio backdrop"
        )
    }

    data class GeneratedImageRecord(
        val id: String,
        val filePath: String,
        val prompt: String,
        val aspectLabel: String,
        val createdAtMs: Long
    )

    sealed interface GenerationResult {
        data class Success(val record: GeneratedImageRecord, val bitmap: Bitmap) : GenerationResult
        data class Error(val message: String) : GenerationResult
    }

    private const val TAG = "ImageGenManager"
    const val IMAGE_MODEL_ID = "gemini-nano-banana-2.1"
    private const val IMAGE_TIMEOUT_MS = 60_000L
    private const val DIR_IMAGES = "generated_images"

    fun imagesDir(ctx: Context): File =
        File(ctx.filesDir, DIR_IMAGES).apply { mkdirs() }

    suspend fun generateOrEdit(
        ctx: Context,
        prompt: String,
        template: StyleTemplate = StyleTemplate.NONE,
        aspectPreset: AspectPreset = AspectPreset.SQUARE,
        referenceBitmap: Bitmap? = null,
        isHindi: Boolean = false
    ): GenerationResult = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext GenerationResult.Error(
                if (isHindi) "कृपया चित्र बनाने के लिए विवरण (prompt) लिखें।"
                else "Please enter a prompt describing the image."
            )
        }

        if (!GeminiBrain.isNetworkAvailable(ctx)) {
            return@withContext GenerationResult.Error(
                if (isHindi) "AI इमेज जेनरेशन के लिए इंटरनेट कनेक्शन आवश्यक है।"
                else "Internet connection is required for AI image generation."
            )
        }

        if (FirebaseApp.getApps(ctx).isEmpty() && FirebaseApp.initializeApp(ctx) == null) {
            return@withContext GenerationResult.Error(
                "Firebase project max-ai-ff190 is not initialized."
            )
        }
        ensureAppCheckConfigured(ctx)

        val composedPrompt = buildString {
            append(cleanPrompt)
            if (template.promptSuffix.isNotEmpty()) {
                append(", ").append(template.promptSuffix)
            }
        }

        try {
            val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
                val model = Firebase.ai(backend = GeminiBrain.createBackend()).generativeModel(
                    modelName = IMAGE_MODEL_ID,
                    generationConfig = generationConfig {
                        responseModalities = listOf(ResponseModality.IMAGE)
                        imageConfig = ImageConfig.builder()
                            .setAspectRatio(
                                when (aspectPreset) {
                                    AspectPreset.SQUARE -> AspectRatio.SQUARE_1x1
                                    AspectPreset.PORTRAIT -> AspectRatio.PORTRAIT_3x4
                                    AspectPreset.LANDSCAPE -> AspectRatio.LANDSCAPE_16x9
                                    AspectPreset.STORY -> AspectRatio.PORTRAIT_9x16
                                }
                            )
                            .build()
                    },
                    requestOptions = RequestOptions(IMAGE_TIMEOUT_MS)
                )

                val inputContent = content {
                    if (referenceBitmap != null) {
                        image(referenceBitmap)
                    }
                    text(composedPrompt)
                }
                val response = model.generateContent(inputContent)
                val part = response.candidates.firstOrNull()?.content?.parts
                    ?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()
                part?.image
            } ?: return@withContext GenerationResult.Error(
                if (isHindi) "Gemini ने इस अनुरोध पर कोई इमेज नहीं लौटाई। कृपया दूसरा प्रॉम्प्ट आज़माएँ।"
                else "Gemini did not return an image for this prompt. Please try rephrasing."
            )

            val id = UUID.randomUUID().toString()
            val outFile = File(imagesDir(ctx), "max_img_${System.currentTimeMillis()}_$id.png")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            val metaFile = File(imagesDir(ctx), "${outFile.nameWithoutExtension}.meta")
            metaFile.writeText("${aspectPreset.label}\n$cleanPrompt")

            GenerationResult.Success(
                record = GeneratedImageRecord(
                    id = id,
                    filePath = outFile.absolutePath,
                    prompt = cleanPrompt,
                    aspectLabel = aspectPreset.label,
                    createdAtMs = outFile.lastModified()
                ),
                bitmap = bitmap
            )
        } catch (e: TimeoutCancellationException) {
            GenerationResult.Error(
                if (isHindi) "AI इमेज बनाने में 60 सेकंड से अधिक समय लगा। कृपया दोबारा कोशिश करें।"
                else "Image generation timed out after 60 seconds. Please retry."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = GeminiBrain.extractDiagnosticDetail(e)
            val kind = GeminiBrain.classifyError(e)
            Log.e(TAG, "Image generation error [$kind]: $detail")
            val msg = when (kind) {
                GeminiBrain.ErrorKind.QUOTA,
                GeminiBrain.ErrorKind.SERVICE_DISABLED ->
                    "Image generation requires active Firebase Blaze billing & Gemini Image model quota on max-ai-ff190 ($detail)."
                else -> GeminiBrain.formatErrorMessage(
                    kind,
                    isHindi,
                    detail,
                    installSource = detectAppInstallSource(ctx)
                )
            }
            GenerationResult.Error(msg)
        }
    }

    fun listGeneratedImages(ctx: Context): List<GeneratedImageRecord> {
        val files = imagesDir(ctx).listFiles()?.filter { it.isFile && it.extension.equals("png", true) }
            ?: return emptyList()
        return files.map { file ->
            val meta = File(imagesDir(ctx), "${file.nameWithoutExtension}.meta")
            val lines = if (meta.isFile) runCatching { meta.readLines() }.getOrDefault(emptyList()) else emptyList()
            GeneratedImageRecord(
                id = file.nameWithoutExtension,
                filePath = file.absolutePath,
                prompt = lines.drop(1).joinToString(" ").ifBlank { file.name },
                aspectLabel = lines.firstOrNull().orEmpty().ifBlank { "Image" },
                createdAtMs = file.lastModified()
            )
        }.sortedByDescending { it.createdAtMs }
    }

    fun deleteGeneratedImage(ctx: Context, filePath: String) {
        val f = File(filePath)
        val meta = File(imagesDir(ctx), "${f.nameWithoutExtension}.meta")
        f.delete()
        meta.delete()
    }

    fun exportImageToUri(ctx: Context, filePath: String, uri: Uri): Boolean {
        val src = File(filePath)
        if (!src.isFile) return false
        return runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            } != null
        }.getOrDefault(false)
    }

    fun decodeSampledBitmap(ctx: Context, uri: Uri, maxDim: Int = 1280): Bitmap? {
        return runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return null
                val scale = maxOf(raw.width, raw.height).toFloat() / maxDim
                if (scale > 1f) {
                    Bitmap.createScaledBitmap(
                        raw,
                        (raw.width / scale).toInt().coerceAtLeast(1),
                        (raw.height / scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    raw
                }
            }
        }.getOrNull()
    }
}
