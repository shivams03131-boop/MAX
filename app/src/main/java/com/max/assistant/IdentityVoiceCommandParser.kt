package com.max.assistant

import android.content.Context

/**
 * Parses Hindi, English, and Hinglish voice commands related to:
 * 1) User's own Name / Preferred Name / Nickname (always requires confirmation before saving).
 * 2) Querying user's saved identity offline ("Mera naam kya hai?", "Do you remember my name?").
 * 3) Remembering or recalling other people & relationships (confirmation-gated + same-name distinction).
 */
object IdentityVoiceCommandParser {

    enum class PendingIdentityKind {
        SET_PREFERRED_NAME,
        CHANGE_PREFERRED_NAME,
        SET_NICKNAME,
        SET_ASSISTANT_NAME,
        SAVE_PERSON_MEMORY
    }

    data class PendingIdentityConfirmation(
        val kind: PendingIdentityKind,
        val targetName: String,
        val relationship: String = "",
        val notes: String = "",
        val prompt: String,
        val isHindi: Boolean
    )

    sealed interface ParseOutcome {
        data class InstantReply(
            val reply: String,
            val emotion: HaruState = HaruState.HAPPY
        ) : ParseOutcome

        data class NeedsConfirmation(
            val pending: PendingIdentityConfirmation
        ) : ParseOutcome

        data object NotIdentityCommand : ParseOutcome
    }

    private val QUESTION_BLOCKLIST = setOf(
        "what", "who", "which", "kya", "kaun", "kis", "kaise", "yaad", "remember",
        "batao", "bata", "tell", "say", "bulao", "bulati", "bulaate", "bulata",
        "क्या", "कौन", "किस", "कैसे", "याद", "बताओ", "बता", "कहा", "कहाँ",
        "here", "there", "me", "my", "mera", "meri", "tum", "aap", "you", "name", "naam", "नाम",
        "happy", "sad", "tired", "fine", "good", "great", "okay", "ok", "ready", "busy", "hungry",
        "bimar", "theek", "thik", "khush", "udas", "pareshan", "bored", "back", "home"
    )

    fun tryHandle(ctx: Context, cleanedOriginal: String, cleanedLower: String, isHindi: Boolean): ParseOutcome {
        val norm = cleanedLower
            .replace(Regex("[,?!।.]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val origNorm = cleanedOriginal
            .replace(Regex("[,?!।.]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.isBlank()) return ParseOutcome.NotIdentityCommand

        // 0. Assistant identity query ("What is your name?", "Tumhara naam kya hai?", "Who are you?")
        if (isAskAssistantNameQuery(norm)) {
            val profile = UserIdentityStore.loadProfile(ctx)
            val aiName = profile.resolvedAssistantName()
            val userName = profile.activeDisplayName()
            val reply = if (isHindi) {
                if (userName.isNotBlank()) {
                    "मेरा नाम $aiName है, $userName! मैं आपकी पर्सनल AI असिस्टेंट हूँ।"
                } else {
                    "मेरा नाम $aiName है! मैं आपकी पर्सनल AI असिस्टेंट हूँ।"
                }
            } else {
                if (userName.isNotBlank()) {
                    "My name is $aiName, $userName! I'm your personal AI assistant."
                } else {
                    "My name is $aiName! I'm your personal AI assistant."
                }
            }
            return ParseOutcome.InstantReply(reply, HaruState.HAPPY)
        }

        // 0.5 Assistant Name customization command ("Call yourself SONA", "Apna naam SONA rakh lo")
        extractAssistantNameCandidate(origNorm)?.let { newAiName ->
            if (isValidExtractedName(newAiName)) {
                val prompt = if (isHindi) {
                    "क्या मैं अपना नाम बदलकर $newAiName रख लूँ?"
                } else {
                    "Should I change my assistant name to $newAiName?"
                }
                return ParseOutcome.NeedsConfirmation(
                    PendingIdentityConfirmation(
                        kind = PendingIdentityKind.SET_ASSISTANT_NAME,
                        targetName = newAiName,
                        prompt = prompt,
                        isHindi = isHindi
                    )
                )
            }
        }

        // 1. User identity queries ("What is my name?", "Do you remember my name?", "Tum mujhe kya bulaate ho?")
        if (isAskMyNameQuery(norm)) {
            val profile = UserIdentityStore.loadProfile(ctx)
            val active = profile.activeDisplayName()
            val reply = if (active.isBlank()) {
                if (isHindi) {
                    "अभी तुम्हारा कोई नाम सेव नहीं है। मुझे बताओ, मैं तुम्हें किस नाम से बुलाऊँ?"
                } else {
                    "You haven't saved your name with me yet. Tell me what you'd like me to call you!"
                }
            } else {
                val extra = buildList {
                    if (profile.nickname.isNotBlank() && !profile.nickname.equals(active, ignoreCase = true)) {
                        add(if (isHindi) "निकनेम: ${profile.nickname}" else "nickname: ${profile.nickname}")
                    }
                    if (profile.fullName.isNotBlank() && !profile.fullName.equals(active, ignoreCase = true)) {
                        add(if (isHindi) "पूरा नाम: ${profile.fullName}" else "full name: ${profile.fullName}")
                    }
                }.joinToString(", ")
                val extraSuffix = if (extra.isNotBlank()) " ($extra)" else ""
                when {
                    norm.contains("yaad") || norm.contains("remember") || norm.contains("याद") ->
                        if (isHindi) {
                            "हाँ बिल्कुल याद है! तुम्हारा पसंदीदा नाम $active है$extraSuffix।"
                        } else {
                            "Yes, I remember! Your preferred name is $active$extraSuffix."
                        }
                    norm.contains("bula") || norm.contains("call me") || norm.contains("address") ||
                        norm.contains("बुला") || norm.contains("किस नाम") ->
                        if (isHindi) {
                            "मैं तुम्हें $active कहकर बुलाती हूँ$extraSuffix।"
                        } else {
                            "I address you as $active$extraSuffix."
                        }
                    else ->
                        if (isHindi) {
                            "तुम्हारा Preferred Name $active है$extraSuffix।"
                        } else {
                            "Your preferred name is $active$extraSuffix."
                        }
                }
            }
            return ParseOutcome.InstantReply(reply, HaruState.HAPPY)
        }

        // Bare "Remember my name" / "मेरा नाम याद रखो"
        if (norm in setOf("remember my name", "save my name", "मेरा नाम याद रखो", "मेरा नाम याद रखना", "mera naam yaad rakho", "mera naam yaad rakhna")) {
            val profile = UserIdentityStore.loadProfile(ctx)
            val active = profile.activeDisplayName()
            val reply = if (active.isNotBlank()) {
                if (isHindi) "जी, तुम्हारा नाम $active पहले से सेव और याद है।"
                else "Yes, your name $active is already saved."
            } else {
                if (isHindi) "ज़रूर! कृपया अपना नाम बताओ, जैसे 'मेरा नाम शिवम है'।"
                else "Sure! Tell me your name, for example 'My name is Shivam'."
            }
            return ParseOutcome.InstantReply(reply, HaruState.HAPPY)
        }

        // 2. User Nickname set command ("मेरा निकनेम Shivu रख दो", "Set my nickname to Shivu")
        extractNicknameCandidate(origNorm)?.let { nick ->
            if (isValidExtractedName(nick)) {
                val prompt = if (isHindi) {
                    "क्या मैं तुम्हारा निकनेम $nick सेव कर लूँ?"
                } else {
                    "Should I save $nick as your nickname?"
                }
                return ParseOutcome.NeedsConfirmation(
                    PendingIdentityConfirmation(
                        kind = PendingIdentityKind.SET_NICKNAME,
                        targetName = nick,
                        prompt = prompt,
                        isHindi = isHindi
                    )
                )
            }
        }

        // 3. Explicit User Name change command ("मेरा नाम बदलकर Rahul कर दो", "Change my name to Rahul")
        extractChangeNameCandidate(origNorm)?.let { nextName ->
            if (isValidExtractedName(nextName)) {
                val current = UserIdentityStore.loadProfile(ctx).activeDisplayName()
                val prompt = if (isHindi) {
                    if (current.isNotBlank()) {
                        "ठीक है, क्या मैं तुम्हारा Preferred Name $current से बदलकर $nextName कर दूँ?"
                    } else {
                        "क्या मैं तुम्हारा Preferred Name $nextName कर दूँ?"
                    }
                } else {
                    if (current.isNotBlank()) {
                        "Okay, should I change your preferred name from $current to $nextName?"
                    } else {
                        "Should I set your preferred name to $nextName?"
                    }
                }
                return ParseOutcome.NeedsConfirmation(
                    PendingIdentityConfirmation(
                        kind = PendingIdentityKind.CHANGE_PREFERRED_NAME,
                        targetName = nextName,
                        prompt = prompt,
                        isHindi = isHindi
                    )
                )
            }
        }

        // 4. First-time / "Call me X" / "My name is X" / "मुझे X बुलाओ"
        extractSetNameCandidate(origNorm)?.let { userName ->
            if (isValidExtractedName(userName)) {
                val current = UserIdentityStore.loadProfile(ctx).activeDisplayName()
                val isChange = current.isNotBlank() && !current.equals(userName, ignoreCase = true)
                val prompt = if (isHindi) {
                    if (isChange) {
                        "क्या मैं तुम्हारा Preferred Name $current से बदलकर $userName सेव कर लूँ?"
                    } else {
                        "ठीक है! क्या मैं तुम्हारा Preferred Name $userName सेव कर लूँ?"
                    }
                } else {
                    if (isChange) {
                        "Should I update your preferred name from $current to $userName?"
                    } else {
                        "Got it! Should I save $userName as your preferred name?"
                    }
                }
                return ParseOutcome.NeedsConfirmation(
                    PendingIdentityConfirmation(
                        kind = if (isChange) PendingIdentityKind.CHANGE_PREFERRED_NAME else PendingIdentityKind.SET_PREFERRED_NAME,
                        targetName = userName,
                        prompt = prompt,
                        isHindi = isHindi
                    )
                )
            }
        }

        // 5. Querying remembered person ("Rahul के बारे में मैंने क्या बताया था?", "What did I tell you about Rahul?")
        extractPersonQueryName(origNorm)?.let { personQuery ->
            if (isValidExtractedName(personQuery)) {
                val matches = UserIdentityStore.findPeople(ctx, personQuery)
                val reply = formatPersonLookupReply(personQuery, matches, isHindi)
                return ParseOutcome.InstantReply(reply, if (matches.isEmpty()) HaruState.IDLE else HaruState.HAPPY)
            }
        }

        // 6. Remembering another person ("मेरे दोस्त Rahul को याद रखना", "मेरी बहन का नाम Pooja है", "Remember my friend Rahul")
        extractSavePersonCandidate(origNorm)?.let { (personName, relation, notes) ->
            if (isValidExtractedName(personName)) {
                val relLabel = relation.ifBlank { if (isHindi) "परिचित" else "Person" }
                val prompt = if (isHindi) {
                    "क्या मैं तुम्हारी मेमोरी में $personName ($relLabel) को सेव कर लूँ?"
                } else {
                    "Should I remember $personName as your $relLabel?"
                }
                return ParseOutcome.NeedsConfirmation(
                    PendingIdentityConfirmation(
                        kind = PendingIdentityKind.SAVE_PERSON_MEMORY,
                        targetName = personName,
                        relationship = relation,
                        notes = notes,
                        prompt = prompt,
                        isHindi = isHindi
                    )
                )
            }
        }

        return ParseOutcome.NotIdentityCommand
    }

    internal fun formatPersonLookupReply(
        queryName: String,
        matches: List<UserIdentityStore.PersonMemoryEntry>,
        isHindi: Boolean
    ): String {
        if (matches.isEmpty()) {
            return if (isHindi) {
                "मुझे अभी $queryName के बारे में कोई सेव की हुई जानकारी नहीं मिली।"
            } else {
                "I don't have any saved details about $queryName yet."
            }
        }
        if (matches.size == 1) {
            val p = matches.first()
            val relPart = if (p.relationship.isNotBlank()) " (${p.relationship})" else ""
            val notePart = if (p.notes.isNotBlank()) ": ${p.notes}" else ""
            return if (isHindi) {
                "हाँ, मुझे याद है — ${p.name}$relPart$notePart।"
            } else {
                "Yes, I remember ${p.name}$relPart$notePart."
            }
        }
        val listed = matches.mapIndexed { idx, p ->
            val relPart = if (p.relationship.isNotBlank()) p.relationship else if (isHindi) "अन्य" else "Other"
            val notePart = if (p.notes.isNotBlank()) " - ${p.notes}" else ""
            "${idx + 1}) ${p.name} ($relPart$notePart)"
        }.joinToString("; ")
        return if (isHindi) {
            "मेरे पास $queryName नाम के ${matches.size} लोग सेव हैं: $listed।"
        } else {
            "I have ${matches.size} people named $queryName saved: $listed."
        }
    }

    private fun isAskAssistantNameQuery(norm: String): Boolean {
        val phrases = listOf(
            "what is your name", "what's your name", "whats your name", "who are you",
            "tell me your name", "what do i call you", "what should i call you",
            "tumhara naam kya hai", "tumhara name kya hai", "aapka naam kya hai",
            "aapka name kya hai", "tum kaun ho", "aap kaun ho", "apna naam batao",
            "tumhara naam batao", "tumko kya bulau",
            "तुम्हारा नाम क्या है", "तुम्हारा नाम क्या", "आपका नाम क्या है", "आपका नाम क्या",
            "तुम कौन हो", "आप कौन हो", "अपना नाम बताओ", "तुम्हारा नाम बताओ",
            "मैं तुम्हें किस नाम से बुलाऊँ", "मैं तुम्हें क्या बुलाऊँ"
        )
        return phrases.any { norm.contains(it) }
    }

    private fun extractAssistantNameCandidate(orig: String): String? {
        val patterns = listOf(
            Regex("^(?:change|update|set)\\s+your\\s+(?:assistant\\s+)?name\\s+(?:to|as)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:call\\s+yourself|your\\s+new\\s+name\\s+is|from\\s+now\\s+your\\s+name\\s+is|i\\s+will\\s+call\\s+you)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:तुम्हारा|आपका|अपना)\\s+नाम\\s+(?:बदलकर|चेंज\\s+करके)?\\s*(.+?)\\s+(?:रख\\s*दो|रख\\s*लो|रखना|कर\\s*दो|कर\\s*लो|है)$", RegexOption.IGNORE_CASE),
            Regex("^(?:मैं\\s+तुम्हें|तुम्हें)\\s+(.+?)\\s+(?:बुलाऊँगी|बुलाऊँगा|कहकर\\s+बुलाऊँगा|कहकर\\s+बुलाऊँगी|बुलाऊं)$", RegexOption.IGNORE_CASE),
            Regex("^(?:tumhara|aapka|apna)\\s+(?:assistant\\s+)?(?:naam|name)\\s+(?:badalkar|change\\s+karke)?\\s*(.+?)\\s+(?:rakh\\s*do|rakh\\s*lo|rakho|kar\\s*do|kardo)$", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val cand = p.find(orig)?.groupValues?.getOrNull(1)?.let(::cleanExtractedName)
            if (!cand.isNullOrBlank()) return cand
        }
        return null
    }

    private fun isAskMyNameQuery(norm: String): Boolean {
        val phrases = listOf(
            "what is my name", "what's my name", "whats my name",
            "do you remember my name", "do you know my name", "remember my name?",
            "what do you call me", "how do you call me", "how do you address me",
            "which name do you use for me",
            "mera naam kya hai", "mera name kya hai", "mera naam kya h",
            "tumhe mera naam yaad hai", "tumhe mera naam pata hai", "aapko mera naam yaad hai",
            "tum mujhe kya bulaate ho", "tum mujhe kya bulate ho", "tum mujhe kis naam se bulaate ho",
            "tum mujhe kis naam se bulati ho", "mujhe kya bulaati ho", "mujhe kis naam se bulati ho",
            "मेरा नाम क्या है", "मेरा नाम क्या", "मेरा शुभ नाम क्या",
            "तुम्हें मेरा नाम याद है", "क्या तुम्हें मेरा नाम याद है", "आपको मेरा नाम याद है",
            "तुम मुझे किस नाम से बुलाते हो", "तुम मुझे किस नाम से बुलाती हो",
            "तुम मुझे क्या बुलाते हो", "तुम मुझे क्या बुलाती हो"
        )
        return phrases.any { norm.contains(it) }
    }

    private fun extractNicknameCandidate(orig: String): String? {
        val patterns = listOf(
            Regex("^(?:my\\s+nickname\\s+is|call\\s+me\\s+by\\s+nickname|set\\s+my\\s+nickname\\s+(?:to|as))\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mera|मेरा)\\s+(?:nickname|निकनेम|nick\\s*name)\\s+(.+?)\\s+(?:hai|है|rakh\\s+do|rakho|kar\\s+do|रख\\s*दो|रखो|कर\\s*दो|सेव\\s*करो|बनाओ)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mera|मेरा)\\s+(?:nickname|निकनेम|nick\\s*name)\\s+(.+)$", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val cand = p.find(orig)?.groupValues?.getOrNull(1)?.let(::cleanExtractedName)
            if (!cand.isNullOrBlank()) return cand
        }
        return null
    }

    private fun extractChangeNameCandidate(orig: String): String? {
        val patterns = listOf(
            Regex("^(?:change|update|edit|rename)\\s+(?:my|preferred)\\s+name\\s+(?:to|as|into)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:change|update)\\s+what\\s+you\\s+call\\s+me\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरा|मेरे)\\s+(?:पसंदीदा\\s+)?नाम\\s+(?:बदलकर|बदल\\s+कर|चेंज\\s+करके|चेंज\\s+कर\\s+के)\\s+(.+?)\\s+(?:कर\\s*दो|करो|रख\\s*दो|रखो|करना\\s*है|बनाओ)$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरा|मेरे)\\s+(?:पसंदीदा\\s+)?नाम\\s+(.+?)\\s+(?:कर\\s*दो|रख\\s*दो|बदल\\s*दो)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mera|mere)\\s+(?:preferred\\s+)?naam\\s+(?:badalkar|badal\\s+kar|change\\s+karke|change\\s+kar\\s+ke)\\s+(.+?)\\s+(?:kar\\s*do|kardo|rakh\\s*do|karo)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mera|mere)\\s+(?:preferred\\s+)?naam\\s+(.+?)\\s+(?:kar\\s*do|kardo|rakh\\s*do)$", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val cand = p.find(orig)?.groupValues?.getOrNull(1)?.let(::cleanExtractedName)
            if (!cand.isNullOrBlank()) return cand
        }
        return null
    }

    private fun extractSetNameCandidate(orig: String): String? {
        val patterns = listOf(
            Regex("^(?:my\\s+(?:preferred\\s+)?name\\s+is|call\\s+me|address\\s+me\\s+as|you\\s+can\\s+call\\s+me|remember\\s+my\\s+name\\s+(?:is|as))\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरा|मेरे)\\s+(?:पसंदीदा\\s+)?नाम\\s+(.+?)\\s+(?:है|हूँ|हूं|याद\\s*रखो|याद\\s*रखना|सेव\\s*करो|सेव\\s*कर\\s*लो)$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरा|मेरे)\\s+(?:पसंदीदा\\s+)?नाम\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mera|mere)\\s+(?:preferred\\s+)?(?:naam|name)\\s+(.+?)\\s+(?:hai|h|he|yaad\\s*rakho|yaad\\s*rakhna|save\\s*karo)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mera|mere)\\s+(?:preferred\\s+)?(?:naam|name)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:मुझे|मुझको)\\s+(.+?)\\s+(?:बुलाओ|बोलो|कहो|कहा\\s*करो|बुलाया\\s*करो)$", RegexOption.IGNORE_CASE),
            Regex("^(?:mujhe|mujhko)\\s+(.+?)\\s+(?:bulao|bulaya\\s*karo|kaho|bolna)$", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val cand = p.find(orig)?.groupValues?.getOrNull(1)?.let(::cleanExtractedName)
            if (!cand.isNullOrBlank()) return cand
        }
        return null
    }

    private fun extractPersonQueryName(orig: String): String? {
        val patterns = listOf(
            Regex("^(.+?)\\s+(?:के\\s+बारे\\s+में\\s+मैंने\\s+क्या\\s+बताया|के\\s+बारे\\s+में\\s+क्या\\s+बताया|के\\s+बारे\\s+में\\s+क्या\\s+याद\\s+है|के\\s+बारे\\s+में\\s+बताओ|कौन\\s+है|कौन\\s+हैं)(?:\\s+(?:था|थी|थे|है|हूँ))?$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+(?:ke\\s+baare\\s+mein\\s+maine\\s+kya\\s+bataya|ke\\s+baare\\s+mein\\s+kya\\s+yaad\\s+hai|ke\\s+bare\\s+me\\s+kya\\s+bataya|kaun\\s+hai)(?:\\s+(?:tha|thi|the|hai))?$", RegexOption.IGNORE_CASE),
            Regex("^(?:what\\s+did\\s+i\\s+(?:tell|say)\\s+(?:you\\s+)?about|do\\s+you\\s+remember|who\\s+is)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:तुम्हें|क्या\\s+तुम्हें|tumhe|kya\\s+tumhe)\\s+(.+?)\\s+(?:याद\\s+है|yaad\\s+hai)$", RegexOption.IGNORE_CASE)
        )
        val relationPrefix = Regex("^(?:my\\s+[a-zA-Z]+|मेरे\\s+[\\p{L}\\p{M}]+|मेरी\\s+[\\p{L}\\p{M}]+|mere\\s+[a-zA-Z]+|meri\\s+[a-zA-Z]+)\\s+", RegexOption.IGNORE_CASE)
        for (p in patterns) {
            val raw = p.find(orig)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val stripped = relationPrefix.replace(raw, "")
            val cand = cleanExtractedName(stripped)
            if (cand.isNotBlank()) return cand
        }
        return null
    }

    private fun extractSavePersonCandidate(orig: String): Triple<String, String, String>? {
        val relMap = listOf(
            listOf("best friend", "पक्का दोस्त", "जिगरी दोस्त") to "Best Friend",
            listOf("friend", "दोस्त", "मित्र", "dost") to "Friend",
            listOf("sister", "बहन", "दीदी", "behan", "didi") to "Sister",
            listOf("brother", "भाई", "भैया", "bhai", "bhaiya") to "Brother",
            listOf("cousin", "कज़िन") to "Cousin",
            listOf("mother", "mom", "माँ", "मम्मी", "mummy", "maa") to "Mother",
            listOf("father", "dad", "पापा", "पिता", "papa", "pita") to "Father",
            listOf("wife", "पत्नी", "बीवी", "patni", "biwi") to "Wife",
            listOf("husband", "पति", "pati") to "Husband",
            listOf("colleague", "coworker", "सहकर्मी", "ऑफिस") to "Colleague",
            listOf("boss", "मैनेजर", "बॉस", "manager") to "Boss",
            listOf("teacher", "सर", "मैम", "शिक्षक", "sir", "ma'am", "mam") to "Teacher"
        )

        fun normalizeRelation(rawRel: String): String {
            val l = rawRel.lowercase().trim()
            for ((keys, canonical) in relMap) {
                if (keys.any { l.contains(it) }) return canonical
            }
            return rawRel.trim().replaceFirstChar { it.uppercaseChar() }
        }

        // Hindi/Hinglish: "मेरे दोस्त Rahul को याद रखना" / "मेरी बहन का नाम Pooja है"
        val hiPatterns = listOf(
            Regex("^(?:मेरे|मेरी|मेरा|mere|meri|mera)\\s+([\\p{L}\\p{M} ]+?)\\s+(?:का\\s+नाम|की\\s+नाम|ka\\s+naam|ka\\s+name)\\s+([\\p{L}\\p{M}0-9 ._-]+?)(?:\\s+(?:है|hai|हैं|याद\\s*रखो|याद\\s*रखना))?$", RegexOption.IGNORE_CASE),
            Regex("^(?:मेरे|मेरी|मेरा|mere|meri|mera)\\s+([\\p{L}\\p{M} ]+?)\\s+([\\p{L}\\p{M}0-9 ._-]+?)\\s+(?:को\\s+याद\\s+रखना|को\\s+याद\\s+रखो|ko\\s+yaad\\s+rakhna|ko\\s+yaad\\s+rakho)$", RegexOption.IGNORE_CASE),
            Regex("^(?:remember\\s+)?my\\s+([a-zA-Z ]+?)(?:'s\\s+name\\s+is|\\s+is|\\s+named)\\s+([\\p{L}\\p{M}0-9 ._-]+?)(?:\\s+(?:from|in|who|at)\\s+(.+))?$", RegexOption.IGNORE_CASE),
            Regex("^remember\\s+my\\s+([a-zA-Z ]+?)\\s+([\\p{L}\\p{M}0-9 ._-]+?)(?:\\s+(?:from|in|who|at)\\s+(.+))?$", RegexOption.IGNORE_CASE)
        )
        for (p in hiPatterns) {
            val match = p.find(orig) ?: continue
            val rawRel = match.groupValues.getOrNull(1)?.trim().orEmpty()
            val rawName = match.groupValues.getOrNull(2)?.let(::cleanExtractedName).orEmpty()
            val rawNote = match.groupValues.getOrNull(3)?.trim().orEmpty()
            if (rawName.isNotBlank() && isValidExtractedName(rawName)) {
                return Triple(rawName, normalizeRelation(rawRel), rawNote)
            }
        }
        return null
    }

    private fun cleanExtractedName(raw: String): String =
        raw.trim()
            .trim('"', '\'', '.', ',', '!', '?', '।', ':', '-')
            .replace(Regex("\\s+(?:please|pls|plz|यार|भाई|जी|ना|है|हूँ|हूं|hai)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(50)

    private fun isValidExtractedName(candidate: String): Boolean {
        val clean = candidate.trim()
        if (clean.length < 2 || clean.length > 48) return false
        val tokens = clean.lowercase().split(Regex("\\s+"))
        if (tokens.size > 4) return false
        if (tokens.any { it in QUESTION_BLOCKLIST }) return false
        if (clean.any { it.isDigit() } && clean.all { it.isDigit() }) return false
        return clean.any { it.isLetter() }
    }
}
