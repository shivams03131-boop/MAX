package com.max.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * MAX AI Mind: persistent local long-term user-approved memory & searchable conversation history.
 * Strictly blocks saving passwords, OTPs, PINs, API keys, tokens, or payment secrets.
 */
object MaxMindStore {

    enum class MemoryCategory(val labelEn: String, val labelHi: String) {
        PROFILE("Personal Profile", "व्यक्तिगत प्रोफ़ाइल"),
        PREFERENCE("Preference", "पसंद / शैली"),
        WORK("Work & Goals", "काम व लक्ष्य"),
        REMINDER("Important Fact", "महत्वपूर्ण जानकारी")
    }

    data class MemoryEntry(
        val id: String = UUID.randomUUID().toString(),
        val content: String,
        val category: MemoryCategory = MemoryCategory.PREFERENCE,
        val createdAtMs: Long = System.currentTimeMillis(),
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    data class ChatLogEntry(
        val id: String = UUID.randomUUID().toString(),
        val timestampMs: Long = System.currentTimeMillis(),
        val userText: String,
        val assistantReply: String,
        val emotion: String = HaruState.IDLE.name,
        val isHindi: Boolean = false
    )

    sealed interface SaveMemoryResult {
        data class Saved(val entry: MemoryEntry) : SaveMemoryResult
        data class BlockedSensitive(val reason: String) : SaveMemoryResult
        data class Invalid(val reason: String) : SaveMemoryResult
    }

    private const val FILE_MEMORIES = "max_memories.json"
    private const val FILE_CHATS = "max_chat_history.json"
    private const val FILE_SUMMARY = "max_last_summary.txt"
    private const val MAX_CHAT_HISTORY = 120

    private val lock = Any()

    private val SECRET_PATTERNS = listOf(
        Regex("AIza[0-9A-Za-z_\\-]{15,}"),
        Regex("sk-[0-9A-Za-z]{16,}"),
        Regex("eyJ[0-9A-Za-z_\\-]{10,}\\.[0-9A-Za-z_\\-]{10,}"),
        Regex("(?i)(password|passcode|pin\\s*number|atm\\s*pin|cvv|otp|secret\\s*key|private\\s*key|api[ _-]?key|access[ _-]?token|bearer\\s+[A-Za-z0-9._~+/=-]{6,})")
    )

    fun containsSensitiveSecret(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        return SECRET_PATTERNS.any { it.containsMatchIn(trimmed) } ||
            GeminiBrain.redactSensitiveInfo(trimmed) != trimmed
    }

    fun loadMemories(ctx: Context): List<MemoryEntry> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_MEMORIES)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val content = obj.optString("content").trim()
                if (content.isEmpty()) return@mapNotNull null
                val catName = obj.optString("category", MemoryCategory.PREFERENCE.name)
                val cat = MemoryCategory.entries.firstOrNull { it.name == catName }
                    ?: MemoryCategory.PREFERENCE
                MemoryEntry(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    content = content,
                    category = cat,
                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                    updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveMemory(
        ctx: Context,
        content: String,
        category: MemoryCategory = MemoryCategory.PREFERENCE
    ): SaveMemoryResult {
        val clean = content.trim()
        if (clean.length < 3) {
            return SaveMemoryResult.Invalid("Memory must be at least 3 characters.")
        }
        if (containsSensitiveSecret(clean)) {
            WatchmanSecurityManager.recordSecurityEvent(
                ctx,
                WatchmanSecurityManager.EventSeverity.WARNING,
                "Blocked secret from AI Memory",
                "MAX refused to store a potential password, PIN, OTP, API key, or token."
            )
            return SaveMemoryResult.BlockedSensitive(
                "Security Guard blocked saving passwords, OTPs, PINs, API keys, or tokens into AI Memory."
            )
        }
        synchronized(lock) {
            val list = loadMemories(ctx).toMutableList()
            val now = System.currentTimeMillis()
            val existingIdx = list.indexOfFirst { it.content.equals(clean, ignoreCase = true) }
            val entry = if (existingIdx >= 0) {
                list[existingIdx].copy(category = category, updatedAtMs = now).also {
                    list[existingIdx] = it
                }
            } else {
                MemoryEntry(content = clean, category = category, createdAtMs = now, updatedAtMs = now)
                    .also { list.add(0, it) }
            }
            writeMemoriesLocked(ctx, list)
            return SaveMemoryResult.Saved(entry)
        }
    }

    fun updateMemory(
        ctx: Context,
        id: String,
        newContent: String,
        category: MemoryCategory
    ): SaveMemoryResult {
        val clean = newContent.trim()
        if (clean.length < 3) return SaveMemoryResult.Invalid("Memory must be at least 3 characters.")
        if (containsSensitiveSecret(clean)) {
            WatchmanSecurityManager.recordSecurityEvent(
                ctx,
                WatchmanSecurityManager.EventSeverity.WARNING,
                "Blocked secret edit in AI Memory",
                "MAX blocked storing a sensitive token or password."
            )
            return SaveMemoryResult.BlockedSensitive(
                "Security Guard blocked saving sensitive passwords, PINs, or tokens."
            )
        }
        synchronized(lock) {
            val list = loadMemories(ctx).toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return SaveMemoryResult.Invalid("Memory not found.")
            val updated = list[idx].copy(
                content = clean,
                category = category,
                updatedAtMs = System.currentTimeMillis()
            )
            list[idx] = updated
            writeMemoriesLocked(ctx, list)
            return SaveMemoryResult.Saved(updated)
        }
    }

    fun deleteMemory(ctx: Context, id: String) {
        synchronized(lock) {
            val updated = loadMemories(ctx).filterNot { it.id == id }
            writeMemoriesLocked(ctx, updated)
        }
    }

    fun searchMemories(ctx: Context, query: String): List<MemoryEntry> {
        val q = query.trim().lowercase()
        val all = loadMemories(ctx)
        if (q.isEmpty()) return all
        return all.filter {
            it.content.lowercase().contains(q) || it.category.labelEn.lowercase().contains(q)
        }
    }

    /**
     * Extracts a compact user-approved memory + identity + people context block for Gemini without overflowing prompts.
     */
    fun buildRelevantMemoryContext(ctx: Context, query: String, maxItems: Int = 6): String {
        val sections = mutableListOf<String>()
        val identityBlock = UserIdentityStore.buildGeminiIdentityAndPeopleContext(ctx, query)
        if (identityBlock.isNotBlank()) {
            sections.add(identityBlock)
        }
        val all = loadMemories(ctx)
        if (all.isNotEmpty()) {
            val terms = query.lowercase().split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
            val ranked = all.sortedByDescending { entry ->
                val lower = entry.content.lowercase()
                val termHits = terms.count { lower.contains(it) } * 10
                val recencyBonus = if (entry.category == MemoryCategory.PROFILE) 5 else 1
                termHits + recencyBonus
            }.take(maxItems)
            if (ranked.isNotEmpty()) {
                sections.add(ranked.joinToString("\n") { "- [${it.category.labelEn}] ${it.content}" })
            }
        }
        return sections.joinToString("\n")
    }

    fun loadChats(ctx: Context): List<ChatLogEntry> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_CHATS)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val userText = obj.optString("userText").trim()
                val reply = obj.optString("assistantReply").trim()
                if (userText.isEmpty() && reply.isEmpty()) return@mapNotNull null
                ChatLogEntry(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                    userText = userText,
                    assistantReply = reply,
                    emotion = obj.optString("emotion", HaruState.IDLE.name),
                    isHindi = obj.optBoolean("isHindi", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordChatTurn(
        ctx: Context,
        userText: String,
        assistantReply: String,
        emotion: HaruState,
        isHindi: Boolean
    ) {
        val cleanUser = GeminiBrain.redactSensitiveInfo(userText.trim())
        val cleanReply = GeminiBrain.redactSensitiveInfo(assistantReply.trim())
        if (cleanUser.isEmpty() && cleanReply.isEmpty()) return
        synchronized(lock) {
            val list = loadChats(ctx).toMutableList()
            list.add(
                0,
                ChatLogEntry(
                    userText = cleanUser,
                    assistantReply = cleanReply,
                    emotion = emotion.name,
                    isHindi = isHindi
                )
            )
            writeChatsLocked(ctx, list.take(MAX_CHAT_HISTORY))
        }
    }

    fun searchChats(ctx: Context, query: String): List<ChatLogEntry> {
        val q = query.trim().lowercase()
        val all = loadChats(ctx)
        if (q.isEmpty()) return all
        return all.filter {
            it.userText.lowercase().contains(q) || it.assistantReply.lowercase().contains(q)
        }
    }

    fun clearChats(ctx: Context) {
        synchronized(lock) {
            writeChatsLocked(ctx, emptyList())
            File(ctx.filesDir, FILE_SUMMARY).delete()
        }
    }

    fun clearAll(ctx: Context) {
        synchronized(lock) {
            File(ctx.filesDir, FILE_MEMORIES).delete()
            File(ctx.filesDir, FILE_CHATS).delete()
            File(ctx.filesDir, FILE_SUMMARY).delete()
        }
    }

    fun loadLastSummary(ctx: Context): String {
        val f = File(ctx.filesDir, FILE_SUMMARY)
        return if (f.isFile) runCatching { f.readText() }.getOrDefault("") else ""
    }

    fun saveLastSummary(ctx: Context, summary: String) {
        File(ctx.filesDir, FILE_SUMMARY).writeText(summary.trim())
    }

    fun exportJson(ctx: Context): JSONObject {
        val memArr = JSONArray()
        loadMemories(ctx).forEach { m ->
            memArr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("content", m.content)
                    .put("category", m.category.name)
                    .put("createdAtMs", m.createdAtMs)
                    .put("updatedAtMs", m.updatedAtMs)
            )
        }
        val chatArr = JSONArray()
        loadChats(ctx).forEach { c ->
            chatArr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("timestampMs", c.timestampMs)
                    .put("userText", c.userText)
                    .put("assistantReply", c.assistantReply)
                    .put("emotion", c.emotion)
                    .put("isHindi", c.isHindi)
            )
        }
        return JSONObject()
            .put("memories", memArr)
            .put("chats", chatArr)
            .put("summary", loadLastSummary(ctx))
    }

    fun importJson(ctx: Context, root: JSONObject) {
        synchronized(lock) {
            val memArr = root.optJSONArray("memories") ?: JSONArray()
            val importedMemories = (0 until memArr.length()).mapNotNull { idx ->
                val obj = memArr.optJSONObject(idx) ?: return@mapNotNull null
                val content = obj.optString("content").trim()
                if (content.isEmpty() || containsSensitiveSecret(content)) return@mapNotNull null
                val cat = MemoryCategory.entries.firstOrNull { it.name == obj.optString("category") }
                    ?: MemoryCategory.PREFERENCE
                MemoryEntry(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    content = content,
                    category = cat,
                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                    updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                )
            }
            writeMemoriesLocked(ctx, importedMemories)

            val chatArr = root.optJSONArray("chats") ?: JSONArray()
            val importedChats = (0 until chatArr.length()).mapNotNull { idx ->
                val obj = chatArr.optJSONObject(idx) ?: return@mapNotNull null
                val userText = obj.optString("userText").trim()
                val reply = obj.optString("assistantReply").trim()
                if (userText.isEmpty() && reply.isEmpty()) return@mapNotNull null
                ChatLogEntry(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                    userText = userText,
                    assistantReply = reply,
                    emotion = obj.optString("emotion", HaruState.IDLE.name),
                    isHindi = obj.optBoolean("isHindi", false)
                )
            }
            writeChatsLocked(ctx, importedChats.take(MAX_CHAT_HISTORY))

            val sum = root.optString("summary", "")
            if (sum.isNotBlank()) saveLastSummary(ctx, sum)
        }
    }

    private fun writeMemoriesLocked(ctx: Context, list: List<MemoryEntry>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("content", m.content)
                    .put("category", m.category.name)
                    .put("createdAtMs", m.createdAtMs)
                    .put("updatedAtMs", m.updatedAtMs)
            )
        }
        File(ctx.filesDir, FILE_MEMORIES).writeText(arr.toString())
    }

    private fun writeChatsLocked(ctx: Context, list: List<ChatLogEntry>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("timestampMs", c.timestampMs)
                    .put("userText", c.userText)
                    .put("assistantReply", c.assistantReply)
                    .put("emotion", c.emotion)
                    .put("isHindi", c.isHindi)
            )
        }
        File(ctx.filesDir, FILE_CHATS).writeText(arr.toString())
    }
}
