package com.max.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent

/**
 * Official Android phone control APIs (respecting Android 8-16+ permissions and user confirmation).
 */
object PhoneActions {

    data class ContactCandidate(
        val displayName: String,
        val number: String,
        val contactId: Long = 0L,
        val phoneTypeLabel: String = ""
    )

    sealed interface CallLookupResult {
        data class Ready(
            val displayName: String,
            val number: String,
            val contactId: Long = 0L,
            val phoneTypeLabel: String = ""
        ) : CallLookupResult
        data class MultipleMatches(val candidates: List<ContactCandidate>) : CallLookupResult
        data object NoContactsPermission : CallLookupResult
        data object NotFound : CallLookupResult
    }

    enum class MediaAction {
        PLAY_PAUSE, NEXT, PREVIOUS, STOP, VOLUME_UP, VOLUME_DOWN
    }

    sealed interface NotificationReadResult {
        data object PermissionRequired : NotificationReadResult
        data object Empty : NotificationReadResult
        data class Items(val items: List<MaxNotificationListenerService.NotificationSummary>) :
            NotificationReadResult
    }

    private fun granted(ctx: Context, p: String) =
        ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun hasCallPhonePermission(ctx: Context): Boolean =
        granted(ctx, Manifest.permission.CALL_PHONE)

    fun hasContactsPermission(ctx: Context): Boolean =
        granted(ctx, Manifest.permission.READ_CONTACTS)

    sealed interface LaunchAttemptResult {
        data object Launched : LaunchAttemptResult
        data class BlockedInBackground(
            val label: String,
            val notificationPosted: Boolean,
            val isLockScreen: Boolean,
            val reasonDetail: String
        ) : LaunchAttemptResult
        data object Failed : LaunchAttemptResult
    }

    private fun launchWithOutcome(
        ctx: Context,
        label: String,
        packageHint: String,
        intent: Intent,
        isHindi: Boolean = true
    ): LaunchAttemptResult =
        AppLaunchManager.launchExternalIntent(
            ctx = ctx,
            label = label,
            packageHint = packageHint,
            intent = intent,
            isHindi = isHindi
        )

    fun openApp(ctx: Context, spoken: String): Boolean =
        openAppDetailed(ctx, spoken) is UniversalAppLauncher.LaunchOutcome.Launched

    fun openAppDetailed(
        ctx: Context,
        spoken: String,
        isHindi: Boolean = true
    ): UniversalAppLauncher.LaunchOutcome =
        UniversalAppLauncher.resolveAndLaunch(ctx, spoken, isHindi)

    fun openCameraDetailed(ctx: Context, isHindi: Boolean = true): UniversalAppLauncher.LaunchOutcome {
        val cameraIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, cameraIntent)) {
            return when (val r = launchWithOutcome(ctx, "Camera", "camera", cameraIntent, isHindi)) {
                LaunchAttemptResult.Launched -> UniversalAppLauncher.LaunchOutcome.Launched("Camera", "")
                is LaunchAttemptResult.BlockedInBackground -> UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = r.label,
                    packageName = "camera",
                    notificationPosted = r.notificationPosted,
                    isLockScreen = r.isLockScreen,
                    reasonDetail = r.reasonDetail
                )
                LaunchAttemptResult.Failed -> openAppDetailed(ctx, "camera", isHindi)
            }
        }
        return openAppDetailed(ctx, "camera", isHindi)
    }

    fun openCamera(ctx: Context): Boolean =
        openCameraDetailed(ctx) is UniversalAppLauncher.LaunchOutcome.Launched

    fun openSettingsDetailed(ctx: Context, isHindi: Boolean = true): LaunchAttemptResult {
        val intent = Intent(Settings.ACTION_SETTINGS)
        return if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, intent)) {
            launchWithOutcome(ctx, "Settings", "com.android.settings", intent, isHindi)
        } else {
            LaunchAttemptResult.Failed
        }
    }

    fun openSettings(ctx: Context): Boolean =
        openSettingsDetailed(ctx) is LaunchAttemptResult.Launched

    fun openContactsDetailed(ctx: Context, isHindi: Boolean = true): UniversalAppLauncher.LaunchOutcome {
        val contactsIntent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
        if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, contactsIntent)) {
            return when (val r = launchWithOutcome(ctx, "Contacts", "contacts", contactsIntent, isHindi)) {
                LaunchAttemptResult.Launched -> UniversalAppLauncher.LaunchOutcome.Launched("Contacts", "")
                is LaunchAttemptResult.BlockedInBackground -> UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = r.label,
                    packageName = "contacts",
                    notificationPosted = r.notificationPosted,
                    isLockScreen = r.isLockScreen,
                    reasonDetail = r.reasonDetail
                )
                LaunchAttemptResult.Failed -> openAppDetailed(ctx, "contacts", isHindi)
            }
        }
        return openAppDetailed(ctx, "contacts", isHindi)
    }

    fun openContacts(ctx: Context): Boolean =
        openContactsDetailed(ctx) is UniversalAppLauncher.LaunchOutcome.Launched

    fun setAlarmDetailed(
        ctx: Context,
        hour24: Int,
        minute: Int,
        message: String? = null,
        isHindi: Boolean = true
    ): LaunchAttemptResult {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (!message.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
        }
        return launchWithOutcome(ctx, "Alarm", "alarm", intent, isHindi)
    }

    fun setAlarm(ctx: Context, hour24: Int, minute: Int, message: String? = null): Boolean =
        setAlarmDetailed(ctx, hour24, minute, message) is LaunchAttemptResult.Launched

    fun openYouTubeSearchDetailed(
        ctx: Context,
        query: String,
        isHindi: Boolean = true
    ): LaunchAttemptResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return when (val out = openAppDetailed(ctx, "youtube", isHindi)) {
                is UniversalAppLauncher.LaunchOutcome.Launched -> LaunchAttemptResult.Launched
                is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction ->
                    LaunchAttemptResult.BlockedInBackground(
                        label = out.appLabel,
                        notificationPosted = out.notificationPosted,
                        isLockScreen = out.isLockScreen,
                        reasonDetail = out.reasonDetail
                    )
                else -> LaunchAttemptResult.Failed
            }
        }
        val pm = ctx.packageManager
        val youtubeSearch = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra(SearchManager.QUERY, cleanQuery)
        }
        if (UniversalAppLauncher.isIntentResolvable(pm, youtubeSearch)) {
            return launchWithOutcome(ctx, "YouTube", "com.google.android.youtube", youtubeSearch, isHindi)
        }
        val webUri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(cleanQuery))
        val youtubeWeb = Intent(Intent.ACTION_VIEW, webUri).setPackage("com.google.android.youtube")
        if (UniversalAppLauncher.isIntentResolvable(pm, youtubeWeb)) {
            return launchWithOutcome(ctx, "YouTube", "com.google.android.youtube", youtubeWeb, isHindi)
        }
        val browserFallback = Intent(Intent.ACTION_VIEW, webUri)
        if (UniversalAppLauncher.isIntentResolvable(pm, browserFallback)) {
            return launchWithOutcome(ctx, "YouTube", "browser_youtube", browserFallback, isHindi)
        }
        return LaunchAttemptResult.Failed
    }

    fun openYouTubeSearch(ctx: Context, query: String): Boolean =
        openYouTubeSearchDetailed(ctx, query) is LaunchAttemptResult.Launched

    fun openInstagramSectionDetailed(
        ctx: Context,
        query: String? = null,
        isHindi: Boolean = true
    ): LaunchAttemptResult {
        val clean = query?.trim().orEmpty()
        val pm = ctx.packageManager
        if (clean.contains("reel", ignoreCase = true) || clean.contains("रील")) {
            val igReelsIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.instagram.com/reels/")
            ).setPackage("com.instagram.android")
            if (UniversalAppLauncher.isIntentResolvable(pm, igReelsIntent)) {
                return launchWithOutcome(ctx, "Instagram Reels", "com.instagram.android", igReelsIntent, isHindi)
            }
        }
        when (val out = openAppDetailed(ctx, "instagram", isHindi)) {
            is UniversalAppLauncher.LaunchOutcome.Launched -> return LaunchAttemptResult.Launched
            is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction ->
                return LaunchAttemptResult.BlockedInBackground(
                    label = out.appLabel,
                    notificationPosted = out.notificationPosted,
                    isLockScreen = out.isLockScreen,
                    reasonDetail = out.reasonDetail
                )
            else -> Unit
        }
        val webFallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/"))
        return if (UniversalAppLauncher.isIntentResolvable(pm, webFallback)) {
            launchWithOutcome(ctx, "Instagram", "com.instagram.android", webFallback, isHindi)
        } else {
            LaunchAttemptResult.Failed
        }
    }

    fun openInstagramSection(ctx: Context, query: String? = null): Boolean =
        openInstagramSectionDetailed(ctx, query) is LaunchAttemptResult.Launched

    /**
     * Resolves a phone number or contact name for confirmation BEFORE placing or dialing any call.
     * Supports phone numbers directly (for ACTION_DIAL without requiring CALL_PHONE or READ_CONTACTS)
     * and discovers multiple/duplicate matching contacts cleanly.
     */
    fun prepareCall(ctx: Context, nameOrNumber: String): CallLookupResult {
        val query = nameOrNumber.trim()
        if (query.isEmpty()) return CallLookupResult.NotFound

        val digits = normalizeDialDigits(query)
        val digitCount = digits.count { it.isDigit() }
        if (digitCount >= 6 && query.none { it.isLetter() }) {
            return CallLookupResult.Ready(displayName = digits, number = digits)
        }

        if (!granted(ctx, Manifest.permission.READ_CONTACTS)) {
            return CallLookupResult.NoContactsPermission
        }
        val matches = lookupMatchingContacts(ctx, query)
        return when {
            matches.isEmpty() -> CallLookupResult.NotFound
            matches.size == 1 -> {
                val chosen = matches.first()
                CallLookupResult.Ready(
                    displayName = chosen.displayName,
                    number = chosen.number,
                    contactId = chosen.contactId,
                    phoneTypeLabel = chosen.phoneTypeLabel
                )
            }
            else -> CallLookupResult.MultipleMatches(matches.take(5))
        }
    }

    /**
     * Opens the system phone dialer (ACTION_DIAL) with the selected number pre-filled.
     * Never places a call silently and requires no CALL_PHONE permission.
     */
    fun dialNumberDetailed(ctx: Context, number: String, isHindi: Boolean = true): LaunchAttemptResult {
        val safeNumber = normalizeDialDigits(number)
        if (safeNumber.isBlank()) return LaunchAttemptResult.Failed
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(safeNumber)))
        if (!UniversalAppLauncher.isIntentResolvable(ctx.packageManager, dialIntent)) return LaunchAttemptResult.Failed
        return launchWithOutcome(ctx, "Dial $safeNumber", "dialer", dialIntent, isHindi)
    }

    fun dialNumber(ctx: Context, number: String): Boolean =
        dialNumberDetailed(ctx, number) is LaunchAttemptResult.Launched

    /**
     * Executes an outgoing phone action ONLY after explicit user confirmation.
     * Defaults to ACTION_DIAL; uses ACTION_CALL only when preferDirectCall=true and CALL_PHONE is granted.
     */
    fun executeConfirmedCallDetailed(
        ctx: Context,
        number: String,
        preferDirectCall: Boolean = false,
        isHindi: Boolean = true
    ): LaunchAttemptResult {
        val safeNumber = normalizeDialDigits(number)
        if (safeNumber.isBlank()) return LaunchAttemptResult.Failed
        if (preferDirectCall && granted(ctx, Manifest.permission.CALL_PHONE)) {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(safeNumber)))
            if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, callIntent)) {
                return launchWithOutcome(ctx, "Call $safeNumber", "dialer_call", callIntent, isHindi)
            }
        }
        return dialNumberDetailed(ctx, safeNumber, isHindi)
    }

    fun executeConfirmedCall(
        ctx: Context,
        number: String,
        preferDirectCall: Boolean = false
    ): Boolean = executeConfirmedCallDetailed(ctx, number, preferDirectCall) is LaunchAttemptResult.Launched

    internal fun normalizeDialDigits(raw: String): String =
        raw.filterIndexed { index, ch ->
            ch.isDigit() || ch == '#' || ch == '*' || (ch == '+' && index == 0)
        }

    internal fun normalizeNumberForDedup(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    private val CONTACT_ALIAS_GROUPS: List<Set<String>> = listOf(
        setOf(
            "papa", "paapa", "pappa", "dad", "daddy", "father", "pitaji", "pita ji", "abbu", "baba",
            "पापा", "पप्पा", "डैड", "डैडी", "पिताजी", "पापजी"
        ),
        setOf(
            "mummy", "mammi", "mummi", "mom", "mommy", "mother", "maa", "ma", "mumma", "mama",
            "ammi", "mataji", "mata ji", "मम्मी", "मम्मा", "माँ", "मां", "मॉम", "माताजी"
        ),
        setOf("bhai", "bhaiya", "bro", "brother", "भाई", "भैया"),
        setOf("didi", "sister", "sis", "दीदी", "बहन"),
        setOf("chacha", "uncle", "चाचा", "अंकल"),
        setOf("mama", "मामा"),
        setOf("dada", "grandpa", "grandfather", "दादा", "दादाजी"),
        setOf("dadi", "grandma", "grandmother", "दादी", "दादीजी"),
        setOf("nana", "नाना", "नानाजी"),
        setOf("nani", "नानी", "नानीजी")
    )

    private val CONTACT_HONORIFICS = setOf("ji", "jee", "bhai", "bhaiya", "sir", "maam", "जी", "भाई", "भैया", "सर")

    private fun lookupMatchingContacts(ctx: Context, rawName: String): List<ContactCandidate> {
        val cleanedQuery = cleanSpokenContactName(rawName)
        if (cleanedQuery.isBlank()) return emptyList()

        val queryVariants = buildContactQueryVariants(cleanedQuery)
        val queryDigits = normalizeNumberForDedup(cleanedQuery)

        data class RawPhoneRow(
            val contactId: Long,
            val displayName: String,
            val number: String,
            val phoneTypeLabel: String
        )

        val rows = mutableListOf<RawPhoneRow>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL
        )
        try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val normIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                var count = 0
                while (cursor.moveToNext() && count < 10_000) {
                    count++
                    val display = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    val rawNumber = if (numberIdx >= 0) cursor.getString(numberIdx)?.trim().orEmpty() else ""
                    val normNumber = if (normIdx >= 0) cursor.getString(normIdx)?.trim().orEmpty() else ""
                    val number = rawNumber.ifBlank { normNumber }
                    if (display.isBlank() || number.isBlank()) continue

                    val contactId = if (idIdx >= 0) cursor.getLong(idIdx) else 0L
                    val typeLabel = if (typeIdx >= 0) {
                        val type = cursor.getInt(typeIdx)
                        val customLabel = if (labelIdx >= 0) cursor.getString(labelIdx) else null
                        try {
                            ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                                ctx.resources,
                                type,
                                customLabel
                            )?.toString()?.trim().orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                    } else {
                        ""
                    }
                    rows.add(
                        RawPhoneRow(
                            contactId = contactId,
                            displayName = display,
                            number = number,
                            phoneTypeLabel = typeLabel
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }

        if (rows.isEmpty()) return emptyList()

        // Score every row strictly; never return unrelated contacts or fallback row 0.
        data class ScoredRow(val candidate: ContactCandidate, val score: Int)
        val scored = mutableListOf<ScoredRow>()
        for (row in rows) {
            val score = scoreContactMatch(
                queryVariants = queryVariants,
                queryDigits = queryDigits,
                contactDisplayName = row.displayName,
                contactNumber = row.number
            )
            if (score > 0) {
                scored.add(
                    ScoredRow(
                        candidate = ContactCandidate(
                            displayName = row.displayName,
                            number = row.number,
                            contactId = row.contactId,
                            phoneTypeLabel = row.phoneTypeLabel
                        ),
                        score = score
                    )
                )
            }
        }

        if (scored.isEmpty()) return emptyList()

        // Deduplicate identical (contactId_or_displayName, normalized 10-digit number) across sync sources
        // while PRESERVING:
        // - Multiple numbers belonging to the same CONTACT_ID (different normalized numbers)
        // - Distinct contacts with the same display name (different CONTACT_IDs)
        val dedupedMap = LinkedHashMap<String, ScoredRow>()
        for (entry in scored.sortedByDescending { it.score }) {
            val c = entry.candidate
            val personKey = if (c.contactId > 0L) {
                "id:${c.contactId}"
            } else {
                "name:${c.displayName.lowercase()}"
            }
            val numKey = normalizeNumberForDedup(c.number).ifBlank { c.number.trim() }
            val compositeKey = "$personKey|$numKey"
            val existing = dedupedMap[compositeKey]
            if (existing == null) {
                dedupedMap[compositeKey] = entry
            } else {
                val bestScore = maxOf(existing.score, entry.score)
                val bestLabel = existing.candidate.phoneTypeLabel.ifBlank { c.phoneTypeLabel }
                dedupedMap[compositeKey] = ScoredRow(
                    candidate = existing.candidate.copy(phoneTypeLabel = bestLabel),
                    score = bestScore
                )
            }
        }

        val sortedCandidates = dedupedMap.values.sortedWith(
            compareByDescending<ScoredRow> { it.score }
                .thenBy { it.candidate.displayName.lowercase() }
                .thenBy { it.candidate.phoneTypeLabel.lowercase() }
                .thenBy { it.candidate.number }
        )

        val topScore = sortedCandidates.first().score
        // Exact/alias-exact tier (or exact same person's multiple numbers) takes precedence over longer partial matches
        if (topScore >= SCORE_CONTACT_PHONETIC_EXACT) {
            val exactTier = sortedCandidates.filter { it.score >= SCORE_CONTACT_PHONETIC_EXACT }
            return exactTier.map { it.candidate }
        }
        return sortedCandidates.map { it.candidate }
    }

    internal fun cleanSpokenContactName(raw: String): String {
        var cleaned = raw.trim()
            .trimEnd('.', '?', '!', '।', ',')
            .replace(Regex("^(?:please|pls|plz|कृपया|ज़रा|जरा)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:my|mere|मेरा|मेरी|मेरे|to)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:ka|ke|ki|का|के|की)?\\s*(?:number|phone|mobile|नंबर|फोन|फ़ोन|मोबाइल)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+on\\s+(?:phone|mobile)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        // If honorific is attached alongside a name (e.g. "Amit ji"), keep as-is; variants will also strip it.
        return cleaned
    }

    internal fun buildContactQueryVariants(cleaned: String): List<String> {
        val lower = cleaned.lowercase().trim()
        val variants = LinkedHashSet<String>()
        fun addWithAliasAndTranslit(term: String) {
            val t = term.trim().lowercase()
            if (t.isBlank()) return
            variants.add(t)
            if (UniversalAppLauncher.hasDevanagari(t)) {
                val translit = UniversalAppLauncher.devanagariToLatin(t).trim().lowercase()
                if (translit.isNotBlank()) variants.add(translit)
            }
            for (group in CONTACT_ALIAS_GROUPS) {
                if (t in group || (UniversalAppLauncher.hasDevanagari(t) &&
                        UniversalAppLauncher.devanagariToLatin(t) in group)
                ) {
                    variants.addAll(group)
                }
            }
        }

        addWithAliasAndTranslit(lower)
        val tokens = lower.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.size >= 2 && tokens.last() in CONTACT_HONORIFICS) {
            addWithAliasAndTranslit(tokens.dropLast(1).joinToString(" "))
        }
        return variants.toList()
    }

    private fun scoreContactMatch(
        queryVariants: List<String>,
        queryDigits: String,
        contactDisplayName: String,
        contactNumber: String
    ): Int {
        val nameLower = contactDisplayName.lowercase().trim()
        val nameLatin = if (UniversalAppLauncher.hasDevanagari(nameLower)) {
            UniversalAppLauncher.devanagariToLatin(nameLower).lowercase().trim()
        } else {
            nameLower
        }
        val namePhonetic = UniversalAppLauncher.phoneticKey(nameLower)
        val nameTokens = nameLower.split(Regex("[\\s._-]+")).filter { it.isNotBlank() }
        val nameLatinTokens = nameLatin.split(Regex("[\\s._-]+")).filter { it.isNotBlank() }
        val contactDigits = normalizeNumberForDedup(contactNumber)

        if (queryDigits.length >= 4 && contactDigits.isNotBlank()) {
            if (contactDigits == queryDigits) return SCORE_CONTACT_EXACT
            if (contactDigits.endsWith(queryDigits) || contactDigits.contains(queryDigits)) {
                return SCORE_CONTACT_WORD_EXACT
            }
        }

        var bestScore = 0
        for (q in queryVariants) {
            val qCompact = q.replace(Regex("[^\\p{L}\\p{N}]"), "")
            val nCompact = nameLower.replace(Regex("[^\\p{L}\\p{N}]"), "")
            val lCompact = nameLatin.replace(Regex("[^a-z0-9]"), "")
            val qPhonetic = UniversalAppLauncher.phoneticKey(q)

            val isPrimaryQuery = q == queryVariants.firstOrNull()
            val score = when {
                nameLower == q || nameLatin == q ->
                    if (isPrimaryQuery) SCORE_CONTACT_EXACT else SCORE_CONTACT_ALIAS_EXACT
                qCompact.isNotEmpty() && (nCompact == qCompact || lCompact == qCompact) ->
                    SCORE_CONTACT_ALIAS_EXACT
                qPhonetic.length >= 3 && namePhonetic.isNotEmpty() && namePhonetic == qPhonetic ->
                    SCORE_CONTACT_PHONETIC_EXACT
                q.length >= 3 && (
                    nameTokens.any { it == q || UniversalAppLauncher.phoneticKey(it) == qPhonetic } ||
                        nameLatinTokens.any { it == q || UniversalAppLauncher.phoneticKey(it) == qPhonetic }
                    ) ->
                    SCORE_CONTACT_WORD_EXACT
                qCompact.length >= 3 && (nCompact.startsWith(qCompact) || lCompact.startsWith(qCompact)) ->
                    SCORE_CONTACT_PREFIX
                qCompact.length >= 3 && (nCompact.contains(qCompact) || lCompact.contains(qCompact)) ->
                    SCORE_CONTACT_CONTAINS
                else -> 0
            }
            if (score > bestScore) bestScore = score
        }
        return bestScore
    }

    private const val SCORE_CONTACT_EXACT = 1000
    private const val SCORE_CONTACT_ALIAS_EXACT = 950
    private const val SCORE_CONTACT_PHONETIC_EXACT = 900
    private const val SCORE_CONTACT_WORD_EXACT = 800
    private const val SCORE_CONTACT_PREFIX = 700
    private const val SCORE_CONTACT_CONTAINS = 600

    /**
     * Answers a ringing call across Android 8-16 (API 26-36) when the user grants
     * [Manifest.permission.ANSWER_PHONE_CALLS]. `TelecomManager.acceptRingingCall()` was
     * deprecated in API 31 in favor of `InCallService.Call.answer()`, which requires holding
     * the default Phone/Dialer role; keeping `acceptRingingCall()` preserves call-answering
     * compatibility for a non-dialer assistant app.
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun answerCall(ctx: Context): Boolean {
        if (!granted(ctx, Manifest.permission.ANSWER_PHONE_CALLS)) return false
        return try {
            (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall()
            true
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun endCall(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (!granted(ctx, Manifest.permission.ANSWER_PHONE_CALLS)) return false
        return try {
            (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()
        } catch (_: Exception) {
            false
        }
    }

    fun mediaControl(ctx: Context, action: MediaAction): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return try {
            when (action) {
                MediaAction.VOLUME_UP -> {
                    am.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_RAISE,
                        AudioManager.FLAG_SHOW_UI
                    )
                    true
                }
                MediaAction.VOLUME_DOWN -> {
                    am.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_LOWER,
                        AudioManager.FLAG_SHOW_UI
                    )
                    true
                }
                MediaAction.PLAY_PAUSE -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                MediaAction.NEXT -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
                MediaAction.PREVIOUS -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                MediaAction.STOP -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_STOP)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun dispatchMediaKey(am: AudioManager, keyCode: Int): Boolean {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return true
    }

    fun readNotifications(ctx: Context, maxCount: Int = 5): NotificationReadResult {
        if (!MaxNotificationListenerService.isNotificationAccessEnabled(ctx)) {
            return NotificationReadResult.PermissionRequired
        }
        val service = MaxNotificationListenerService.instance
            ?: return NotificationReadResult.PermissionRequired
        val items = service.readRecentNotifications(maxCount)
        return if (items.isEmpty()) NotificationReadResult.Empty else NotificationReadResult.Items(items)
    }
}
