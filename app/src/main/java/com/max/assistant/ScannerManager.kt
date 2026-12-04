package com.max.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Real document & image OCR scanner powered by Google ML Kit (Latin + Devanagari Hindi).
 * Supports FileProvider camera capture (requires CAMERA permission) and zero-permission Photo Picker.
 */
object ScannerManager {

    data class ScanRecord(
        val id: String = UUID.randomUUID().toString(),
        val title: String,
        val imagePath: String,
        val extractedText: String,
        val aiSummary: String = "",
        val createdAtMs: Long = System.currentTimeMillis()
    )

    sealed interface OcrResult {
        data class Recognized(val record: ScanRecord) : OcrResult
        data class Empty(val message: String, val imagePath: String) : OcrResult
        data class Error(val message: String) : OcrResult
    }

    private const val DIR_SCANS = "scans"
    private const val FILE_SCAN_HISTORY = "max_scan_history.json"
    private val lock = Any()

    fun scansDir(ctx: Context): File =
        File(ctx.filesDir, DIR_SCANS).apply { mkdirs() }

    fun createCameraCaptureUri(ctx: Context): Pair<Uri, File> {
        val cacheDir = File(ctx.cacheDir, "camera_capture").apply { mkdirs() }
        val photoFile = File(cacheDir, "scan_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            ctx,
            "${ctx.packageName}.fileprovider",
            photoFile
        )
        return uri to photoFile
    }

    suspend fun recognizeFromUri(
        ctx: Context,
        uri: Uri,
        preferDevanagari: Boolean = true
    ): OcrResult = withContext(Dispatchers.IO) {
        val bitmap = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull() ?: return@withContext OcrResult.Error("Unable to decode selected image for scanning.")
        recognizeFromBitmap(ctx, bitmap, preferDevanagari)
    }

    suspend fun recognizeFromBitmap(
        ctx: Context,
        bitmap: Bitmap,
        preferDevanagari: Boolean = true
    ): OcrResult = withContext(Dispatchers.IO) {
        try {
            val savedFile = File(scansDir(ctx), "scan_${System.currentTimeMillis()}.jpg")
            FileOutputStream(savedFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }

            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val latinText = runRecognizer(
                inputImage,
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            )
            val devaText = if (preferDevanagari) {
                runCatching {
                    runRecognizer(
                        inputImage,
                        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
                    )
                }.getOrDefault("")
            } else {
                ""
            }

            val merged = mergeRecognizedText(latinText, devaText)
            if (merged.isBlank()) {
                return@withContext OcrResult.Empty(
                    message = "No readable text detected in this image.",
                    imagePath = savedFile.absolutePath
                )
            }

            val title = merged.lineSequence().firstOrNull { it.isNotBlank() }?.take(36)
                ?: "Scanned Document"
            val record = ScanRecord(
                title = title,
                imagePath = savedFile.absolutePath,
                extractedText = merged
            )
            saveScanRecord(ctx, record)
            OcrResult.Recognized(record)
        } catch (e: Exception) {
            OcrResult.Error(e.message ?: "ML Kit OCR failed on this image.")
        }
    }

    internal fun mergeRecognizedText(latin: String, devanagari: String): String {
        val cleanLatin = latin.trim()
        val cleanDeva = devanagari.trim()
        if (cleanDeva.isEmpty()) return cleanLatin
        if (cleanLatin.isEmpty()) return cleanDeva
        val hasHindiChars = cleanDeva.any { it in '\u0900'..'\u097F' }
        return if (hasHindiChars && cleanDeva != cleanLatin) {
            buildString {
                append(cleanDeva)
                if (!cleanDeva.contains(cleanLatin.take(24))) {
                    append("\n\n").append(cleanLatin)
                }
            }
        } else {
            cleanLatin
        }
    }

    private suspend fun runRecognizer(
        inputImage: InputImage,
        recognizer: com.google.mlkit.vision.text.TextRecognizer
    ): String = suspendCancellableCoroutine { cont ->
        recognizer.process(inputImage)
            .addOnSuccessListener { result ->
                recognizer.close()
                if (cont.isActive) cont.resume(result.text.orEmpty())
            }
            .addOnFailureListener { exc ->
                recognizer.close()
                if (cont.isActive) cont.resumeWithException(exc)
            }
    }

    fun loadScanHistory(ctx: Context): List<ScanRecord> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_SCAN_HISTORY)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                ScanRecord(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    title = o.optString("title"),
                    imagePath = o.optString("imagePath"),
                    extractedText = o.optString("extractedText"),
                    aiSummary = o.optString("aiSummary"),
                    createdAtMs = o.optLong("createdAtMs", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveScanRecord(ctx: Context, record: ScanRecord) {
        synchronized(lock) {
            val list = loadScanHistory(ctx).toMutableList()
            val idx = list.indexOfFirst { it.id == record.id }
            if (idx >= 0) list[idx] = record else list.add(0, record)
            writeHistoryLocked(ctx, list.take(50))
        }
    }

    fun deleteScanRecord(ctx: Context, id: String) {
        synchronized(lock) {
            val list = loadScanHistory(ctx)
            list.firstOrNull { it.id == id }?.imagePath?.let { path ->
                if (path.isNotBlank()) File(path).delete()
            }
            writeHistoryLocked(ctx, list.filterNot { it.id == id })
        }
    }

    fun exportTextToUri(ctx: Context, text: String, uri: Uri): Boolean {
        return runCatching {
            ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(text) } != null
        }.getOrDefault(false)
    }

    private fun writeHistoryLocked(ctx: Context, list: List<ScanRecord>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("imagePath", s.imagePath)
                    .put("extractedText", s.extractedText)
                    .put("aiSummary", s.aiSummary)
                    .put("createdAtMs", s.createdAtMs)
            )
        }
        File(ctx.filesDir, FILE_SCAN_HISTORY).writeText(arr.toString())
    }
}
