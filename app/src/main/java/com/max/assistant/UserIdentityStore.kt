package com.max.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Persistent offline-first store for the user's personal identity profile ("My Name",
 * "Preferred Name", "Nickname", pronunciation, language, and addressing style) as well as
 * explicitly confirmed "People I Know" entries.
 *
 * All data stays private on-device in MODE_PRIVATE files and enforces MaxMindStore's secret-blocking rules.
 */
object UserIdentityStore {

    enum class LanguagePreference(val labelEn: String, val labelHi: String) {
        AUTO("Auto (Hindi / English / Hinglish)", "ऑटो (हिंदी / English / Hinglish)"),
        HINDI("Hindi (हिंदी)", "हिंदी"),
        ENGLISH("English", "English"),
        HINGLISH("Hinglish", "Hinglish")
    }

    enum class AddressMode(val labelEn: String, val labelHi: String) {
        PREFERRED_NAME("Preferred Name", "पसंदीदा नाम (Preferred Name)"),
        NICKNAME("Nickname (Casual)", "निकनेम (अपनापन)"),
        FULL_NAME("My Full Name", "पूरा नाम (Formal)"),
        NATURAL("Natural / Context-Aware", "प्राकृतिक (अवसर अनुसार)")
    }

    const val DEFAULT_ASSISTANT_NAME = "MAX"
    val ASSISTANT_NAME_PRESETS = listOf("MAX", "SONA", "JARVIS", "My Assistant")

    fun sanitizeAssistantName(raw: String?): String =
        raw.orEmpty()
            .replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(32)
            .ifBlank { DEFAULT_ASSISTANT_NAME }

    data class UserIdentityProfile(
        val fullName: String = "",
        val preferredName: String = "",
        val nickname: String = "",
        val pronunciation: String = "",
        val assistantName: String = DEFAULT_ASSISTANT_NAME,
        val languagePreference: LanguagePreference = LanguagePreference.AUTO,
        val addressMode: AddressMode = AddressMode.PREFERRED_NAME,
        val confirmedName: Boolean = false,
        val savedNames: List<String> = emptyList(),
        val updatedAtMs: Long = 0L
    ) {
        fun resolvedAssistantName(): String = sanitizeAssistantName(assistantName)

        fun hasAnyName(): Boolean =
            preferredName.isNotBlank() || fullName.isNotBlank() || nickname.isNotBlank()

        fun activeDisplayName(): String = when (addressMode) {
            AddressMode.PREFERRED_NAME ->
                preferredName.ifBlank { nickname }.ifBlank { fullName }
            AddressMode.NICKNAME ->
                nickname.ifBlank { preferredName }.ifBlank { fullName }
            AddressMode.FULL_NAME ->
                fullName.ifBlank { preferredName }.ifBlank { nickname }
            AddressMode.NATURAL ->
                preferredName.ifBlank { nickname }.ifBlank { fullName }
        }.trim()

        fun sanitized(): UserIdentityProfile {
            val cleanFull = fullName.trim().take(60)
            val cleanPref = preferredName.trim().take(60)
            val cleanNick = nickname.trim().take(60)
            val cleanPron = pronunciation.trim().take(80)
            val cleanAssistant = sanitizeAssistantName(assistantName)
            val distinctNames = buildList<String> {
                listOf(cleanPref, cleanFull, cleanNick).plus(savedNames)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { candidate ->
                        if (none { it.equals(candidate, ignoreCase = true) }) {
                            add(candidate)
                        }
                    }
            }.take(10)
            return copy(
                fullName = cleanFull,
                preferredName = cleanPref,
                nickname = cleanNick,
                pronunciation = cleanPron,
                assistantName = cleanAssistant,
                savedNames = distinctNames
            )
        }
    }

    data class PersonMemoryEntry(
        val id: String = UUID.randomUUID().toString(),
        val name: String,
        val relationship: String = "",
        val notes: String = "",
        val confirmed: Boolean = true,
        val createdAtMs: Long = System.currentTimeMillis(),
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    sealed interface SaveOutcome<out T> {
        data class Saved<T>(val data: T) : SaveOutcome<T>
        data class BlockedSensitive(val reason: String) : SaveOutcome<Nothing>
        data class Invalid(val reason: String) : SaveOutcome<Nothing>
    }

    data class ImportSummary(
        val profileRestored: Boolean,
        val peopleImported: Int,
        val memoriesImported: Int,
        val chatsImported: Int,
        val blockedSensitiveCount: Int
    )

    private const val FILE_IDENTITY = "max_identity_profile.json"
    private const val FILE_PEOPLE = "max_people_memory.json"
    private val lock = Any()

    fun hasContactsPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun loadProfile(ctx: Context): UserIdentityProfile = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_IDENTITY)
        if (!file.isFile) {
            return MaxPreferenceStore(ctx).loadUserProfileSnapshot() ?: UserIdentityProfile()
        }
        return try {
            val obj = JSONObject(file.readText())
            profileFromJson(obj)
        } catch (_: Exception) {
            MaxPreferenceStore(ctx).loadUserProfileSnapshot() ?: UserIdentityProfile()
        }
    }

    fun saveProfile(ctx: Context, rawProfile: UserIdentityProfile): SaveOutcome<UserIdentityProfile> {
        val clean = rawProfile.sanitized()
        val combined = listOf(
            clean.fullName,
            clean.preferredName,
            clean.nickname,
            clean.pronunciation,
            clean.assistantName
        )
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (combined.isNotEmpty() && MaxMindStore.containsSensitiveSecret(combined)) {
            WatchmanSecurityManager.recordSecurityEvent(
                ctx,
                WatchmanSecurityManager.EventSeverity.WARNING,
                "Blocked secret in User Identity",
                "MAX refused to store a sensitive token or password in user profile fields."
            )
            return SaveOutcome.BlockedSensitive(
                "Security Guard blocked saving passwords, PINs, OTPs, or tokens in identity fields."
            )
        }
        val withStamp = clean.copy(
            confirmedName = clean.hasAnyName() && clean.confirmedName,
            updatedAtMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            writeProfileLocked(ctx, withStamp)
        }
        return SaveOutcome.Saved(withStamp)
    }

    fun setConfirmedAssistantName(
        ctx: Context,
        newAssistantName: String
    ): SaveOutcome<UserIdentityProfile> {
        val trimmed = newAssistantName.trim().take(32)
        if (trimmed.isBlank()) {
            return SaveOutcome.Invalid("Assistant name cannot be blank.")
        }
        if (MaxMindStore.containsSensitiveSecret(trimmed)) {
            return SaveOutcome.BlockedSensitive(
                "Security Guard blocked saving sensitive tokens or passwords as assistant name."
            )
        }
        synchronized(lock) {
            val current = loadProfile(ctx)
            val updated = current.copy(
                assistantName = sanitizeAssistantName(trimmed),
                updatedAtMs = System.currentTimeMillis()
            ).sanitized()
            writeProfileLocked(ctx, updated)
            return SaveOutcome.Saved(updated)
        }
    }

    fun resetProfile(ctx: Context): UserIdentityProfile {
        val defaults = UserIdentityProfile(
            assistantName = DEFAULT_ASSISTANT_NAME,
            updatedAtMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            File(ctx.filesDir, FILE_IDENTITY).delete()
            MaxPreferenceStore(ctx).clearUserProfileSnapshot()
        }
        return defaults
    }

    /**
     * Sets or changes the user's Preferred Name cleanly on the single user profile
     * (never creates duplicate user profiles).
     */
    fun setConfirmedPreferredName(
        ctx: Context,
        newName: String,
        alsoSetFullNameIfBlank: Boolean = true
    ): SaveOutcome<UserIdentityProfile> {
        val cleanName = newName.trim().take(60)
        if (cleanName.isBlank()) {
            return SaveOutcome.Invalid("Name cannot be blank.")
        }
        if (MaxMindStore.containsSensitiveSecret(cleanName)) {
            return SaveOutcome.BlockedSensitive("Security Guard blocked saving sensitive tokens or passwords as a name.")
        }
        synchronized(lock) {
            val current = loadProfile(ctx)
            val updatedFull = if (alsoSetFullNameIfBlank && current.fullName.isBlank()) cleanName else current.fullName
            val updatedHistory = buildList {
                add(cleanName)
                current.savedNames
                    .filterNot { it.equals(cleanName, ignoreCase = true) || it.equals(current.preferredName, ignoreCase = true) }
                    .forEach { add(it) }
                if (current.preferredName.isNotBlank() && !current.preferredName.equals(cleanName, ignoreCase = true)) {
                    add(current.preferredName)
                }
            }.distinctBy { it.lowercase() }.take(10)

            val updated = current.copy(
                fullName = updatedFull,
                preferredName = cleanName,
                confirmedName = true,
                savedNames = updatedHistory,
                updatedAtMs = System.currentTimeMillis()
            ).sanitized()
            writeProfileLocked(ctx, updated)
            return SaveOutcome.Saved(updated)
        }
    }

    fun setConfirmedNickname(ctx: Context, newNickname: String): SaveOutcome<UserIdentityProfile> {
        val cleanNick = newNickname.trim().take(60)
        if (cleanNick.isBlank()) {
            return SaveOutcome.Invalid("Nickname cannot be blank.")
        }
        if (MaxMindStore.containsSensitiveSecret(cleanNick)) {
            return SaveOutcome.BlockedSensitive("Security Guard blocked sensitive text in nickname.")
        }
        synchronized(lock) {
            val current = loadProfile(ctx)
            val updated = current.copy(
                nickname = cleanNick,
                preferredName = current.preferredName.ifBlank { cleanNick },
                confirmedName = true,
                savedNames = (listOf(cleanNick) + current.savedNames).distinctBy { it.lowercase() }.take(10),
                updatedAtMs = System.currentTimeMillis()
            ).sanitized()
            writeProfileLocked(ctx, updated)
            return SaveOutcome.Saved(updated)
        }
    }

    fun removeSavedName(ctx: Context, nameToRemove: String): UserIdentityProfile {
        synchronized(lock) {
            val current = loadProfile(ctx)
            val next = current.copy(
                fullName = if (current.fullName.equals(nameToRemove, ignoreCase = true)) "" else current.fullName,
                preferredName = if (current.preferredName.equals(nameToRemove, ignoreCase = true)) "" else current.preferredName,
                nickname = if (current.nickname.equals(nameToRemove, ignoreCase = true)) "" else current.nickname,
                savedNames = current.savedNames.filterNot { it.equals(nameToRemove, ignoreCase = true) },
                updatedAtMs = System.currentTimeMillis()
            )
            val corrected = if (next.preferredName.isBlank() && next.fullName.isBlank() && next.nickname.isBlank()) {
                next.copy(confirmedName = false)
            } else {
                next
            }
            writeProfileLocked(ctx, corrected)
            return corrected
        }
    }

    fun loadPeople(ctx: Context): List<PersonMemoryEntry> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_PEOPLE)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                personFromJson(obj)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Saves a person into "People I Know".
     * Distinguishes people with the same name when their relationship differs
     * (e.g., Rahul - Friend vs Rahul - Colleague).
     */
    fun addOrUpdatePerson(
        ctx: Context,
        name: String,
        relationship: String = "",
        notes: String = "",
        forceDistinctEntry: Boolean = false
    ): SaveOutcome<PersonMemoryEntry> {
        val cleanName = name.trim().take(60)
        val cleanRel = relationship.trim().take(48)
        val cleanNotes = notes.trim().take(240)
        if (cleanName.isBlank()) {
            return SaveOutcome.Invalid("Person name cannot be empty.")
        }
        val combined = "$cleanName $cleanRel $cleanNotes"
        if (MaxMindStore.containsSensitiveSecret(combined)) {
            return SaveOutcome.BlockedSensitive("Security Guard blocked saving sensitive tokens or passwords in people memory.")
        }

        synchronized(lock) {
            val list = loadPeople(ctx).toMutableList()
            val now = System.currentTimeMillis()
            val matchIndex = if (forceDistinctEntry) {
                -1
            } else {
                list.indexOfFirst { existing ->
                    existing.name.equals(cleanName, ignoreCase = true) &&
                        existing.relationship.equals(cleanRel, ignoreCase = true)
                }
            }
            val result = if (matchIndex >= 0) {
                val old = list[matchIndex]
                val mergedNotes = when {
                    cleanNotes.isBlank() -> old.notes
                    old.notes.isBlank() -> cleanNotes
                    old.notes.contains(cleanNotes, ignoreCase = true) -> old.notes
                    else -> "${old.notes}; $cleanNotes".take(240)
                }
                old.copy(
                    relationship = cleanRel.ifBlank { old.relationship },
                    notes = mergedNotes,
                    confirmed = true,
                    updatedAtMs = now
                ).also { list[matchIndex] = it }
            } else {
                PersonMemoryEntry(
                    name = cleanName,
                    relationship = cleanRel,
                    notes = cleanNotes,
                    confirmed = true,
                    createdAtMs = now,
                    updatedAtMs = now
                ).also { list.add(0, it) }
            }
            writePeopleLocked(ctx, list)
            return SaveOutcome.Saved(result)
        }
    }

    fun editPerson(
        ctx: Context,
        id: String,
        name: String,
        relationship: String,
        notes: String
    ): SaveOutcome<PersonMemoryEntry> {
        val cleanName = name.trim().take(60)
        val cleanRel = relationship.trim().take(48)
        val cleanNotes = notes.trim().take(240)
        if (cleanName.isBlank()) {
            return SaveOutcome.Invalid("Person name cannot be empty.")
        }
        if (MaxMindStore.containsSensitiveSecret("$cleanName $cleanRel $cleanNotes")) {
            return SaveOutcome.BlockedSensitive("Security Guard blocked sensitive secrets in people memory.")
        }
        synchronized(lock) {
            val list = loadPeople(ctx).toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return SaveOutcome.Invalid("Person record not found.")
            val updated = list[idx].copy(
                name = cleanName,
                relationship = cleanRel,
                notes = cleanNotes,
                updatedAtMs = System.currentTimeMillis()
            )
            list[idx] = updated
            writePeopleLocked(ctx, list)
            return SaveOutcome.Saved(updated)
        }
    }

    fun deletePerson(ctx: Context, id: String) {
        synchronized(lock) {
            val updated = loadPeople(ctx).filterNot { it.id == id }
            writePeopleLocked(ctx, updated)
        }
    }

    fun findPeople(ctx: Context, query: String): List<PersonMemoryEntry> {
        val q = query.trim().lowercase()
        val all = loadPeople(ctx)
        if (q.isEmpty()) return all
        return all.filter { entry ->
            entry.name.lowercase().contains(q) ||
                entry.relationship.lowercase().contains(q) ||
                entry.notes.lowercase().contains(q)
        }
    }

    fun clearAllMemory(ctx: Context) {
        synchronized(lock) {
            File(ctx.filesDir, FILE_IDENTITY).delete()
            File(ctx.filesDir, FILE_PEOPLE).delete()
            MaxPreferenceStore(ctx).clearUserProfileSnapshot()
        }
        MaxMindStore.clearAll(ctx)
    }

    /**
     * Compact user-identity & relevant-people summary injected into Gemini prompts.
     * Returns empty string when nothing confirmed is configured so prompts stay clean.
     */
    fun buildGeminiIdentityAndPeopleContext(ctx: Context, query: String): String {
        val profile = loadProfile(ctx)
        val people = loadPeople(ctx)
        val lines = mutableListOf<String>()

        val hasCustomAssistant = !profile.resolvedAssistantName().equals(DEFAULT_ASSISTANT_NAME, ignoreCase = true)
        if (profile.hasAnyName() || profile.languagePreference != LanguagePreference.AUTO || hasCustomAssistant) {
            val activeName = profile.activeDisplayName()
            val parts = buildList {
                add("Assistant Name: ${profile.resolvedAssistantName()}")
                if (activeName.isNotBlank()) add("Preferred way to address user: $activeName")
                if (profile.fullName.isNotBlank() && !profile.fullName.equals(activeName, ignoreCase = true)) {
                    add("User Full Name: ${profile.fullName}")
                }
                if (profile.nickname.isNotBlank() && !profile.nickname.equals(activeName, ignoreCase = true)) {
                    add("Nickname: ${profile.nickname}")
                }
                if (profile.pronunciation.isNotBlank()) {
                    add("Pronunciation hint: ${profile.pronunciation}")
                }
                add("Address preference: ${profile.addressMode.labelEn}")
                add("Language preference: ${profile.languagePreference.labelEn}")
            }
            lines.add("User Identity: ${parts.joinToString(" | ")}")
        }

        if (people.isNotEmpty()) {
            val qLower = query.lowercase()
            val relevant = people.filter { p ->
                qLower.contains(p.name.lowercase()) ||
                    (p.relationship.isNotBlank() && qLower.contains(p.relationship.lowercase()))
            }.ifEmpty { people.take(4) }.take(5)
            relevant.forEach { p ->
                val rel = if (p.relationship.isNotBlank()) " (${p.relationship})" else ""
                val note = if (p.notes.isNotBlank()) " — ${p.notes}" else ""
                lines.add("Known person: ${p.name}$rel$note")
            }
        }

        return lines.joinToString("\n")
    }

    /**
     * Applies user's configured Name Pronunciation cleanly for TTS playback
     * without altering visible UI text.
     */
    fun applyTtsPronunciation(spokenText: String, profile: UserIdentityProfile): String {
        val pron = profile.pronunciation.trim()
        if (pron.isBlank()) return spokenText
        var result = spokenText
        val targets = listOf(profile.preferredName, profile.fullName, profile.nickname)
            .map { it.trim() }
            .filter { it.length >= 2 && !it.equals(pron, ignoreCase = true) }
            .distinctBy { it.lowercase() }
        for (target in targets) {
            val escaped = Regex.escape(target)
            val pattern = if (target.any { it in '\u0900'..'\u097F' }) {
                Regex(escaped)
            } else {
                Regex("\\b$escaped\\b", RegexOption.IGNORE_CASE)
            }
            result = pattern.replace(result, Regex.escapeReplacement(pron))
        }
        return result
    }

    fun profileToJson(profile: UserIdentityProfile): JSONObject = JSONObject()
        .put("fullName", profile.fullName)
        .put("preferredName", profile.preferredName)
        .put("nickname", profile.nickname)
        .put("pronunciation", profile.pronunciation)
        .put("assistantName", profile.resolvedAssistantName())
        .put("languagePreference", profile.languagePreference.name)
        .put("addressMode", profile.addressMode.name)
        .put("confirmedName", profile.confirmedName)
        .put("savedNames", JSONArray().apply { profile.savedNames.forEach { put(it) } })
        .put("updatedAtMs", profile.updatedAtMs)

    fun profileFromJson(obj: JSONObject): UserIdentityProfile {
        val lang = LanguagePreference.entries.firstOrNull {
            it.name == obj.optString("languagePreference")
        } ?: LanguagePreference.AUTO
        val addr = AddressMode.entries.firstOrNull {
            it.name == obj.optString("addressMode")
        } ?: AddressMode.PREFERRED_NAME
        val namesArr = obj.optJSONArray("savedNames") ?: JSONArray()
        val names = (0 until namesArr.length()).mapNotNull { i ->
            namesArr.optString(i).trim().takeIf { it.isNotBlank() }
        }
        return UserIdentityProfile(
            fullName = obj.optString("fullName", ""),
            preferredName = obj.optString("preferredName", ""),
            nickname = obj.optString("nickname", ""),
            pronunciation = obj.optString("pronunciation", ""),
            assistantName = obj.optString("assistantName", DEFAULT_ASSISTANT_NAME),
            languagePreference = lang,
            addressMode = addr,
            confirmedName = obj.optBoolean("confirmedName", false),
            savedNames = names,
            updatedAtMs = obj.optLong("updatedAtMs", 0L)
        ).sanitized()
    }

    fun peopleToJsonArray(people: List<PersonMemoryEntry>): JSONArray = JSONArray().apply {
        people.forEach { p ->
            put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("relationship", p.relationship)
                    .put("notes", p.notes)
                    .put("confirmed", p.confirmed)
                    .put("createdAtMs", p.createdAtMs)
                    .put("updatedAtMs", p.updatedAtMs)
            )
        }
    }

    private fun personFromJson(obj: JSONObject): PersonMemoryEntry? {
        val name = obj.optString("name").trim()
        if (name.isEmpty()) return null
        return PersonMemoryEntry(
            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = name,
            relationship = obj.optString("relationship", "").trim(),
            notes = obj.optString("notes", "").trim(),
            confirmed = obj.optBoolean("confirmed", true),
            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
        )
    }

    fun exportAllMemoryJson(ctx: Context): JSONObject {
        val mind = MaxMindStore.exportJson(ctx)
        return JSONObject()
            .put("schemaVersion", 2)
            .put("app", "MAX AI Memory")
            .put("exportedAtMs", System.currentTimeMillis())
            .put("identityProfile", profileToJson(loadProfile(ctx)))
            .put("people", peopleToJsonArray(loadPeople(ctx)))
            .put("memories", mind.optJSONArray("memories") ?: JSONArray())
            .put("chats", mind.optJSONArray("chats") ?: JSONArray())
            .put("summary", mind.optString("summary", ""))
    }

    fun importAllMemoryJson(ctx: Context, root: JSONObject): ImportSummary {
        var blockedCount = 0
        var profileRestored = false

        val idObj = root.optJSONObject("identityProfile") ?: root.optJSONObject("identity")
        if (idObj != null) {
            val candidate = profileFromJson(idObj)
            val combined = "${candidate.fullName} ${candidate.preferredName} ${candidate.nickname} ${candidate.pronunciation} ${candidate.assistantName}"
            if (MaxMindStore.containsSensitiveSecret(combined)) {
                blockedCount++
            } else {
                synchronized(lock) { writeProfileLocked(ctx, candidate) }
                profileRestored = true
            }
        }

        val peopleArr = root.optJSONArray("people")
        var importedPeople = 0
        if (peopleArr != null) {
            val existing = loadPeople(ctx).toMutableList()
            for (i in 0 until peopleArr.length()) {
                val obj = peopleArr.optJSONObject(i) ?: continue
                val p = personFromJson(obj) ?: continue
                if (MaxMindStore.containsSensitiveSecret("${p.name} ${p.relationship} ${p.notes}")) {
                    blockedCount++
                    continue
                }
                val dupIdx = existing.indexOfFirst {
                    it.id == p.id || (it.name.equals(p.name, ignoreCase = true) && it.relationship.equals(p.relationship, ignoreCase = true))
                }
                if (dupIdx >= 0) {
                    val mergedNotes = when {
                        p.notes.isBlank() -> existing[dupIdx].notes
                        existing[dupIdx].notes.isBlank() -> p.notes
                        existing[dupIdx].notes.contains(p.notes, ignoreCase = true) -> existing[dupIdx].notes
                        else -> "${existing[dupIdx].notes}; ${p.notes}".take(240)
                    }
                    existing[dupIdx] = existing[dupIdx].copy(notes = mergedNotes, updatedAtMs = maxOf(existing[dupIdx].updatedAtMs, p.updatedAtMs))
                } else {
                    existing.add(p)
                }
                importedPeople++
            }
            synchronized(lock) { writePeopleLocked(ctx, existing) }
        }

        val memArr = root.optJSONArray("memories") ?: JSONArray()
        var importedMemories = 0
        for (i in 0 until memArr.length()) {
            val obj = memArr.optJSONObject(i) ?: continue
            val content = obj.optString("content").trim()
            if (content.isEmpty()) continue
            if (MaxMindStore.containsSensitiveSecret(content)) {
                blockedCount++
                continue
            }
            val cat = MaxMindStore.MemoryCategory.entries.firstOrNull {
                it.name == obj.optString("category")
            } ?: MaxMindStore.MemoryCategory.PREFERENCE
            if (MaxMindStore.saveMemory(ctx, content, cat) is MaxMindStore.SaveMemoryResult.Saved) {
                importedMemories++
            }
        }

        val chatArr = root.optJSONArray("chats") ?: JSONArray()
        var importedChats = 0
        if (chatArr.length() > 0) {
            val currentChats = MaxMindStore.loadChats(ctx).toMutableList()
            for (i in 0 until chatArr.length()) {
                val obj = chatArr.optJSONObject(i) ?: continue
                val u = obj.optString("userText").trim()
                val a = obj.optString("assistantReply").trim()
                if (u.isEmpty() && a.isEmpty()) continue
                if (MaxMindStore.containsSensitiveSecret("$u $a")) {
                    blockedCount++
                    continue
                }
                val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                if (currentChats.none { it.id == id || (it.userText == u && it.assistantReply == a) }) {
                    val emotion = HaruState.entries.firstOrNull { it.name == obj.optString("emotion") } ?: HaruState.IDLE
                    MaxMindStore.recordChatTurn(ctx, u, a, emotion, obj.optBoolean("isHindi", false))
                    importedChats++
                }
            }
        }

        val sum = root.optString("summary", "").trim()
        if (sum.isNotBlank() && !MaxMindStore.containsSensitiveSecret(sum)) {
            MaxMindStore.saveLastSummary(ctx, sum)
        }

        return ImportSummary(
            profileRestored = profileRestored,
            peopleImported = importedPeople,
            memoriesImported = importedMemories,
            chatsImported = importedChats,
            blockedSensitiveCount = blockedCount
        )
    }

    private fun writeProfileLocked(ctx: Context, profile: UserIdentityProfile) {
        val clean = profile.sanitized()
        File(ctx.filesDir, FILE_IDENTITY).writeText(profileToJson(clean).toString())
        MaxPreferenceStore(ctx).saveUserProfileSnapshot(clean)
    }

    private fun writePeopleLocked(ctx: Context, list: List<PersonMemoryEntry>) {
        File(ctx.filesDir, FILE_PEOPLE).writeText(peopleToJsonArray(list).toString())
    }
}
