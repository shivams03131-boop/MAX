package com.max.assistant

import android.content.Context
import android.util.Log
import org.json.JSONObject

/**
 * Validates and selects the active Live2D Cubism model bundle inside assets/.
 *
 * Strictly verifies genuine Cubism .moc3 binaries (MOC3 magic header + non-empty payload),
 * declared textures, expressions, motions, and EyeBlink/LipSync groups. Never loads fake/empty
 * .moc3 files and safely preserves the working Haru model until a genuine replacement passes
 * validation in assets/MaxGirl/.
 */
object Live2DModelCatalog {
    private const val TAG = "Live2DModelCatalog"

    const val PREFERRED_MODEL_DIR = "MaxGirl"
    const val FALLBACK_MODEL_DIR = "Haru"
    private const val MIN_VALID_MOC3_BYTES = 64

    data class ModelPackReport(
        val modelDir: String,
        val model3JsonFile: String,
        val isValidCubismPack: Boolean,
        val hasValidMoc3: Boolean,
        val hasPhysics: Boolean,
        val textureCount: Int,
        val expressionNames: List<String>,
        val motionGroups: List<String>,
        val hasEyeBlinkGroup: Boolean,
        val hasLipSyncGroup: Boolean,
        val missingOrInvalidItems: List<String>
    )

    fun isValidMoc3Bytes(bytes: ByteArray): Boolean {
        if (bytes.size < MIN_VALID_MOC3_BYTES) return false
        // Authentic Live2D Cubism 3/4/5 .moc3 binaries start with ASCII "MOC3"
        return bytes[0] == 'M'.code.toByte() &&
            bytes[1] == 'O'.code.toByte() &&
            bytes[2] == 'C'.code.toByte() &&
            bytes[3] == '3'.code.toByte()
    }

    fun selectActiveModelDir(context: Context?): String {
        if (context == null) return FALLBACK_MODEL_DIR
        val preferred = validateModelPack(context, PREFERRED_MODEL_DIR)
        if (preferred.isValidCubismPack) {
            Log.i(TAG, "Validated replacement Live2D model pack in assets/$PREFERRED_MODEL_DIR")
            return PREFERRED_MODEL_DIR
        }
        return FALLBACK_MODEL_DIR
    }

    fun inspectStatus(context: Context): Pair<ModelPackReport, ModelPackReport> {
        val replacement = validateModelPack(context, PREFERRED_MODEL_DIR)
        val fallback = validateModelPack(context, FALLBACK_MODEL_DIR)
        return replacement to fallback
    }

    fun validateModelPack(context: Context, modelDir: String): ModelPackReport {
        val model3Name = "$modelDir.model3.json"
        val missing = mutableListOf<String>()

        val jsonBytes = readAssetOrNull(context, "$modelDir/$model3Name")
        if (jsonBytes == null || jsonBytes.isEmpty()) {
            missing += "$modelDir/$model3Name"
            return ModelPackReport(
                modelDir = modelDir,
                model3JsonFile = model3Name,
                isValidCubismPack = false,
                hasValidMoc3 = false,
                hasPhysics = false,
                textureCount = 0,
                expressionNames = emptyList(),
                motionGroups = emptyList(),
                hasEyeBlinkGroup = false,
                hasLipSyncGroup = false,
                missingOrInvalidItems = missing
            )
        }

        val root = try {
            JSONObject(jsonBytes.decodeToString())
        } catch (_: Exception) {
            missing += "$modelDir/$model3Name (invalid JSON)"
            return ModelPackReport(
                modelDir = modelDir,
                model3JsonFile = model3Name,
                isValidCubismPack = false,
                hasValidMoc3 = false,
                hasPhysics = false,
                textureCount = 0,
                expressionNames = emptyList(),
                motionGroups = emptyList(),
                hasEyeBlinkGroup = false,
                hasLipSyncGroup = false,
                missingOrInvalidItems = missing
            )
        }

        val refs = root.optJSONObject("FileReferences")
        if (refs == null) {
            missing += "FileReferences block in $model3Name"
            return ModelPackReport(
                modelDir = modelDir,
                model3JsonFile = model3Name,
                isValidCubismPack = false,
                hasValidMoc3 = false,
                hasPhysics = false,
                textureCount = 0,
                expressionNames = emptyList(),
                motionGroups = emptyList(),
                hasEyeBlinkGroup = false,
                hasLipSyncGroup = false,
                missingOrInvalidItems = missing
            )
        }

        val mocRel = refs.optString("Moc", "")
        val mocBytes = if (mocRel.isNotBlank()) readAssetOrNull(context, "$modelDir/$mocRel") else null
        val validMoc = mocBytes != null && isValidMoc3Bytes(mocBytes)
        if (!validMoc) {
            missing += if (mocRel.isBlank()) "FileReferences.Moc" else "$modelDir/$mocRel (missing or invalid MOC3)"
        }

        val physicsRel = refs.optString("Physics", "")
        val hasPhysics = physicsRel.isNotBlank() &&
            (readAssetOrNull(context, "$modelDir/$physicsRel")?.isNotEmpty() == true)
        if (!hasPhysics) {
            missing += if (physicsRel.isBlank()) "FileReferences.Physics" else "$modelDir/$physicsRel"
        }

        val texturesJson = refs.optJSONArray("Textures")
        var validTextures = 0
        if (texturesJson == null || texturesJson.length() == 0) {
            missing += "FileReferences.Textures"
        } else {
            for (i in 0 until texturesJson.length()) {
                val texRel = texturesJson.optString(i, "")
                val texBytes = if (texRel.isNotBlank()) readAssetOrNull(context, "$modelDir/$texRel") else null
                if (texBytes != null && texBytes.isNotEmpty()) {
                    validTextures++
                } else {
                    missing += "$modelDir/$texRel"
                }
            }
        }

        val expressions = mutableListOf<String>()
        val expArray = refs.optJSONArray("Expressions")
        if (expArray != null) {
            for (i in 0 until expArray.length()) {
                val item = expArray.optJSONObject(i) ?: continue
                val name = item.optString("Name", "")
                val file = item.optString("File", "")
                if (name.isNotBlank() && file.isNotBlank() &&
                    readAssetOrNull(context, "$modelDir/$file")?.isNotEmpty() == true
                ) {
                    expressions += name
                } else if (file.isNotBlank()) {
                    missing += "$modelDir/$file"
                }
            }
        }

        val motionGroups = mutableListOf<String>()
        val motionsObj = refs.optJSONObject("Motions")
        if (motionsObj == null) {
            missing += "FileReferences.Motions"
        } else {
            val keys = motionsObj.keys()
            while (keys.hasNext()) {
                val group = keys.next()
                val arr = motionsObj.optJSONArray(group) ?: continue
                var groupHasFile = false
                for (i in 0 until arr.length()) {
                    val mObj = arr.optJSONObject(i) ?: continue
                    val file = mObj.optString("File", "")
                    if (file.isNotBlank() && readAssetOrNull(context, "$modelDir/$file")?.isNotEmpty() == true) {
                        groupHasFile = true
                    } else if (file.isNotBlank()) {
                        missing += "$modelDir/$file"
                    }
                }
                if (groupHasFile) {
                    motionGroups += group
                }
            }
        }

        val groups = root.optJSONArray("Groups")
        var hasEyeBlink = false
        var hasLipSync = false
        if (groups != null) {
            for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                when (g.optString("Name")) {
                    "EyeBlink" -> hasEyeBlink = (g.optJSONArray("Ids")?.length() ?: 0) > 0
                    "LipSync" -> hasLipSync = (g.optJSONArray("Ids")?.length() ?: 0) > 0
                }
            }
        }

        val isReady = validMoc && validTextures > 0 && motionGroups.isNotEmpty() && missing.none {
            it.endsWith("(missing or invalid MOC3)") || it.endsWith(".model3.json")
        }

        return ModelPackReport(
            modelDir = modelDir,
            model3JsonFile = model3Name,
            isValidCubismPack = isReady && validMoc && validTextures > 0 && motionGroups.isNotEmpty(),
            hasValidMoc3 = validMoc,
            hasPhysics = hasPhysics,
            textureCount = validTextures,
            expressionNames = expressions,
            motionGroups = motionGroups,
            hasEyeBlinkGroup = hasEyeBlink,
            hasLipSyncGroup = hasLipSync,
            missingOrInvalidItems = missing
        )
    }

    private fun readAssetOrNull(context: Context, assetPath: String): ByteArray? = try {
        context.assets.open(assetPath).use { it.readBytes() }
    } catch (_: Exception) {
        null
    }
}
