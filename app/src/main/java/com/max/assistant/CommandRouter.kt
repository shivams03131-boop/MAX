package com.max.assistant

import android.content.Context
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Turns Hindi, English, and Hinglish spoken text into official Android phone actions
 * without unnecessarily calling Gemini for direct device commands.
 */
object CommandRouter {

    sealed interface CommandOutcome {
        data class Handled(
            val reply: String,
            val emotion: HaruState = HaruState.HAPPY,
            val requestsContactsPermission: Boolean = false,
            val playStoreFallbackQuery: String? = null,
            val disabledPackageName: String? = null
        ) : CommandOutcome

        data class NeedsCallConfirmation(
            val displayName: String,
            val number: String,
            val prompt: String,
            val phoneTypeLabel: String = ""
        ) : CommandOutcome

        data class NeedsContactDisambiguation(
            val candidates: List<PhoneActions.ContactCandidate>,
            val prompt: String
        ) : CommandOutcome

        data class NeedsAppDisambiguation(
            val choices: List<UniversalAppLauncher.AppChoice>,
            val prompt: String
        ) : CommandOutcome

        data class NeedsSocialCommentDraft(
            val platform: String,
            val topicHint: String,
            val isHindi: Boolean
        ) : CommandOutcome

        data class NeedsDeviceConfirmation(
            val actionType: DeviceCommandParser.ConfirmedActionType,
            val title: String,
            val prompt: String
        ) : CommandOutcome

        data class NeedsDevicePermission(
            val permission: DeviceControlManager.PermissionKind,
            val prompt: String
        ) : CommandOutcome

        data class OpenDeviceControlScreen(val reply: String) : CommandOutcome
        data class ShowInstalledApps(
            val apps: List<UniversalAppLauncher.InstalledAppInfo>,
            val initialQuery: String = "",
            val reply: String
        ) : CommandOutcome
        data class BackgroundLaunchBlocked(
            val appLabel: String,
            val packageName: String,
            val notificationPosted: Boolean,
            val isLockScreen: Boolean,
            val reasonDetail: String,
            val reply: String
        ) : CommandOutcome
        data class StopBackgroundListening(val reply: String) : CommandOutcome
        data class NeedsNotificationAccess(val prompt: String) : CommandOutcome
        data class NeedsIdentityConfirmation(
            val pending: IdentityVoiceCommandParser.PendingIdentityConfirmation
        ) : CommandOutcome
        data class Greeting(val cleanText: String) : CommandOutcome
        data object NotACommand : CommandOutcome
    }

    private const val DEFAULT_MAX_WAKE_PATTERN = "max|मैक्स|मेक्स|मैक्क्स|macs|mex|macks"

    private fun buildAssistantNameAlternation(assistantName: String): String {
        val clean = UserIdentityStore.sanitizeAssistantName(assistantName)
        if (clean.equals(UserIdentityStore.DEFAULT_ASSISTANT_NAME, ignoreCase = true)) {
            return DEFAULT_MAX_WAKE_PATTERN
        }
        return "${Regex.escape(clean)}|$DEFAULT_MAX_WAKE_PATTERN"
    }

    fun stripLeadingWakePhrase(
        raw: String,
        assistantName: String = UserIdentityStore.DEFAULT_ASSISTANT_NAME
    ): String {
        val trimmed = raw.trim()
        val alt = buildAssistantNameAlternation(assistantName)
        val prefixRegex = Regex(
            "^(?:(?:hey|hi|hii|ok|okay|hello|हे|हाय|हेलो|हैलो|ओके|सुनो|अरे)\\s+)?(?:$alt)[,.:\\s।-]+",
            RegexOption.IGNORE_CASE
        )
        val suffixRegex = Regex(
            "[,\\s]+(?:$alt)\\s*([.?!।]*)$",
            RegexOption.IGNORE_CASE
        )
        val withoutPrefix = prefixRegex.replaceFirst(trimmed, "").trim()
        return suffixRegex.replace(withoutPrefix, "$1").trim()
    }

    fun isStopVoiceCommand(
        raw: String,
        assistantName: String = UserIdentityStore.DEFAULT_ASSISTANT_NAME
    ): Boolean {
        val norm = raw.trim().lowercase()
            .replace(Regex("[,?!।.]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val staticMatches = setOf(
            "stop max",
            "max stop",
            "stop listening max",
            "max stop listening",
            "stop listening",
            "स्टॉप मैक्स",
            "मैक्स स्टॉप",
            "मैक्स सुनना बंद करो",
            "सुनना बंद करो",
            "सुनना बंद",
            "सुनना बंद कर दो",
            "लिसनिंग बंद करो"
        )
        if (norm in staticMatches) return true
        val customLower = UserIdentityStore.sanitizeAssistantName(assistantName).lowercase()
        if (customLower != "max") {
            return norm in setOf(
                "stop $customLower",
                "$customLower stop",
                "stop listening $customLower",
                "$customLower stop listening",
                "स्टॉप $customLower",
                "$customLower स्टॉप",
                "$customLower सुनना बंद करो"
            )
        }
        return false
    }

    fun handle(
        ctx: Context,
        raw: String,
        nowTime: LocalTime = LocalTime.now(),
        nowDate: LocalDate = LocalDate.now()
    ): CommandOutcome {
        val assistantName = UserIdentityStore.loadProfile(ctx).resolvedAssistantName()
        val rawLower = raw.trim().lowercase()
        val rawHi = raw.any { it in '\u0900'..'\u097F' } || isHinglish(rawLower)
        if (isStopVoiceCommand(raw, assistantName)) {
            val stopMsg = if (rawHi) {
                "ठीक है, बैकग्राउंड लिसनिंग बंद कर रही हूँ।"
            } else {
                "Okay, stopping background voice listening."
            }
            return CommandOutcome.StopBackgroundListening(stopMsg)
        }

        val command = stripLeadingWakePhrase(raw, assistantName)
        val t = command.trim().lowercase().trimEnd('.', '?', '!', '।')
            .replace(Regex("^(?:please|pls|plz|कृपया|ज़रा|जरा)\\s+"), "")
            .replace(Regex("\\s+(?:please|pls|plz|कृपया|ना)$"), "")
            .trim()
        if (t.isBlank()) return CommandOutcome.NotACommand

        val hi = command.any { it in '\u0900'..'\u097F' } || isHinglish(t)
        fun has(vararg k: String) = k.any { t.contains(it) }
        fun msg(h: String, e: String) = if (hi) h else e
        val acc = MaxAccessibilityService.instance
        val needAcc = msg(
            "पहले Accessibility सेटिंग में MAX चालू कीजिए।",
            "Please enable MAX in Accessibility settings first."
        )

        // --- Greeting (triggers Haru greeting animation; Gemini or local reply handles response) ---
        if (listOf("हाय", "हेलो", "हैलो", "नमस्ते", "hi", "hello", "hey", "namaste", "good morning", "good evening")
                .any { t == it || t.startsWith("$it ") } && t.length <= 24
        ) {
            return CommandOutcome.Greeting(command)
        }

        // --- Time & Date (local instant response, no Gemini call) ---
        if (has(
                "time batao", "time kya", "what time", "what's the time", "current time",
                "kitne baje", "कितने बजे", "समय क्या", "टाइम बताओ", "समय बताओ"
            ) || t == "time" || t == "समय"
        ) {
            val formatted = nowTime.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
            val reply = msg("अभी $formatted बजे हैं।", "It is currently $formatted.")
            return CommandOutcome.Handled(reply, HaruState.HAPPY)
        }

        if (has(
                "today's date", "what date", "aaj ki tarikh", "date batao",
                "आज की तारीख", "तारीख क्या", "तारीख बताओ"
            )
        ) {
            val formatted = nowDate.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH))
            val reply = msg("आज $formatted है।", "Today is $formatted.")
            return CommandOutcome.Handled(reply, HaruState.HAPPY)
        }

        // --- Personal Identity, Name & People Memory (offline-capable, confirmation-gated) ---
        when (val idOutcome = IdentityVoiceCommandParser.tryHandle(ctx, command, t, hi)) {
            is IdentityVoiceCommandParser.ParseOutcome.InstantReply ->
                return CommandOutcome.Handled(idOutcome.reply, idOutcome.emotion)
            is IdentityVoiceCommandParser.ParseOutcome.NeedsConfirmation ->
                return CommandOutcome.NeedsIdentityConfirmation(idOutcome.pending)
            IdentityVoiceCommandParser.ParseOutcome.NotIdentityCommand -> Unit
        }

        // --- Installed Apps List & Search (zero Gemini dependency) ---
        if (isInstalledAppsListRequest(t)) {
            val installedApps = UniversalAppLauncher.listLaunchableAppsSorted(ctx, includeDisabled = false)
            val preview = installedApps.take(8).joinToString(", ") { it.displayLabel }
            val reply = if (installedApps.isEmpty()) {
                msg(
                    "अभी कोई लॉन्च करने योग्य ऐप नहीं मिला।",
                    "No launchable apps were found right now."
                )
            } else {
                msg(
                    "आपके फोन में ${installedApps.size} लॉन्च करने योग्य ऐप मिले हैं, जैसे $preview। सूची से किसी भी ऐप को चुनकर खोल सकते हैं।",
                    "I found ${installedApps.size} launchable apps on your phone, including $preview. Pick or speak any app name to open it."
                )
            }
            return CommandOutcome.ShowInstalledApps(
                apps = installedApps,
                initialQuery = "",
                reply = reply
            )
        }

        val searchQuery = extractInstalledAppSearchQuery(t)
        if (!searchQuery.isNullOrBlank()) {
            val matches = UniversalAppLauncher.searchInstalledApps(ctx, searchQuery)
            val reply = if (matches.isEmpty()) {
                msg(
                    "\"$searchQuery\" से मिलता कोई इंस्टॉल ऐप नहीं मिला।",
                    "No installed apps matched \"$searchQuery\"."
                )
            } else {
                val preview = matches.take(5).joinToString(", ") { it.displayLabel }
                msg(
                    "\"$searchQuery\" से मिलते ${matches.size} ऐप मिले: $preview।",
                    "Found ${matches.size} matching apps for \"$searchQuery\": $preview."
                )
            }
            return CommandOutcome.ShowInstalledApps(
                apps = UniversalAppLauncher.listLaunchableAppsSorted(ctx, includeDisabled = false),
                initialQuery = searchQuery,
                reply = reply
            )
        }

        // --- Local Device & System Controls (zero Gemini dependency) ---
        DeviceCommandParser.tryHandle(ctx, t, hi)?.let { return it }

        // --- Notifications (explicit NotificationListenerService permission required) ---
        if (has(
                "read notification", "read my notification", "check notification",
                "नोटिफिकेशन पढ़ो", "नोटिफिकेशन सुनाओ", "नोटिफिकेशन बताओ",
                "notification padho", "notification batao", "notification sunao"
            )
        ) {
            return when (val result = PhoneActions.readNotifications(ctx)) {
                PhoneActions.NotificationReadResult.PermissionRequired ->
                    CommandOutcome.NeedsNotificationAccess(
                        msg(
                            "नोटिफिकेशन पढ़ने के लिए पहले Notification Access अनुमति दीजिए।",
                            "Please grant Notification Access permission first so I can read your notifications."
                        )
                    )
                PhoneActions.NotificationReadResult.Empty ->
                    CommandOutcome.Handled(
                        msg("अभी कोई नया नोटिफिकेशन नहीं है।", "You have no new notifications right now."),
                        HaruState.IDLE
                    )
                is PhoneActions.NotificationReadResult.Items -> {
                    val summary = result.items.take(3).joinToString(". ") { item ->
                        listOf(item.appName, item.title, item.text)
                            .filter { it.isNotBlank() }
                            .joinToString(": ")
                    }
                    val prefix = msg("आपके हाल के नोटिफिकेशन: ", "Here are your recent notifications: ")
                    CommandOutcome.Handled(prefix + summary, HaruState.IDLE)
                }
            }
        }

        // --- Alarms ---
        if (has("alarm", "अलार्म")) {
            val parsed = parseAlarmTime(t)
            if (parsed != null) {
                val (hour, minute) = parsed
                return when (val alarmRes = PhoneActions.setAlarmDetailed(ctx, hour, minute, "MAX Alarm", hi)) {
                    PhoneActions.LaunchAttemptResult.Launched -> {
                        val timeLabel = String.format(Locale.ENGLISH, "%02d:%02d", hour, minute)
                        CommandOutcome.Handled(
                            msg("$timeLabel का अलार्म सेट कर रही हूँ।", "Setting an alarm for $timeLabel."),
                            HaruState.HAPPY
                        )
                    }
                    is PhoneActions.LaunchAttemptResult.BlockedInBackground -> CommandOutcome.BackgroundLaunchBlocked(
                        appLabel = alarmRes.label,
                        packageName = "alarm",
                        notificationPosted = alarmRes.notificationPosted,
                        isLockScreen = alarmRes.isLockScreen,
                        reasonDetail = alarmRes.reasonDetail,
                        reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                            appLabel = alarmRes.label,
                            notificationPosted = alarmRes.notificationPosted,
                            isLockScreen = alarmRes.isLockScreen,
                            isHindi = hi
                        )
                    )
                    PhoneActions.LaunchAttemptResult.Failed -> CommandOutcome.Handled(
                        msg("अलार्म सेट करने में दिक्कत आई।", "I couldn't open the clock app to set that alarm."),
                        HaruState.SAD
                    )
                }
            }
        }

        // --- Calls (answer / end / confirmation-gated outgoing call or dial) ---
        if (has(
                "कॉल उठा", "कॉल रिसीव", "फोन उठा", "फ़ोन उठा", "कॉल रिसिव",
                "answer the call", "answer call", "receive call", "receive the call",
                "pick up the call", "pick up", "call uthao"
            )
        ) {
            return if (PhoneActions.answerCall(ctx)) {
                CommandOutcome.Handled(msg("ठीक है, कॉल उठा रही हूँ।", "Okay, answering the call."), HaruState.HAPPY)
            } else {
                CommandOutcome.Handled(
                    msg("कॉल नहीं उठा पाई। फ़ोन की अनुमति देखिए।", "I couldn't answer. Please check the phone permission."),
                    HaruState.SAD
                )
            }
        }

        if (has(
                "कॉल काट", "फोन काट", "फ़ोन काट", "कॉल कट",
                "cut the call", "end the call", "end call", "reject the call", "call kaat"
            )
        ) {
            return if (PhoneActions.endCall(ctx)) {
                CommandOutcome.Handled(msg("कॉल काट दी।", "Call ended."), HaruState.IDLE)
            } else {
                CommandOutcome.Handled(msg("कॉल नहीं काट पाई।", "I couldn't end the call."), HaruState.SAD)
            }
        }

        val callName = if (extractAppToOpen(t) == null) extractCallTarget(t) else null
        if (!callName.isNullOrBlank()) {
            return when (val lookup = PhoneActions.prepareCall(ctx, callName)) {
                is PhoneActions.CallLookupResult.Ready -> {
                    val labelPart = if (lookup.phoneTypeLabel.isNotBlank()) {
                        "${lookup.phoneTypeLabel}, ${lookup.number}"
                    } else {
                        lookup.number
                    }
                    CommandOutcome.NeedsCallConfirmation(
                        displayName = lookup.displayName,
                        number = lookup.number,
                        phoneTypeLabel = lookup.phoneTypeLabel,
                        prompt = msg(
                            "क्या मैं ${lookup.displayName} ($labelPart) को डायल करूँ? हाँ बोलिए या बटन दबाइए।",
                            "Should I dial ${lookup.displayName} ($labelPart)? Say yes or tap to confirm."
                        )
                    )
                }
                is PhoneActions.CallLookupResult.MultipleMatches -> {
                    val summary = lookup.candidates.take(5).joinToString(", ") { candidate ->
                        val typePart = if (candidate.phoneTypeLabel.isNotBlank()) {
                            "${candidate.phoneTypeLabel}, ${candidate.number}"
                        } else {
                            candidate.number
                        }
                        "${candidate.displayName} ($typePart)"
                    }
                    CommandOutcome.NeedsContactDisambiguation(
                        candidates = lookup.candidates,
                        prompt = msg(
                            "एक से ज़्यादा कॉन्टैक्ट/नंबर मिले: $summary। बताइए किसे डायल करना है?",
                            "I found multiple matching contacts/numbers: $summary. Which one should I dial?"
                        )
                    )
                }
                PhoneActions.CallLookupResult.NoContactsPermission ->
                    CommandOutcome.Handled(
                        reply = msg(
                            "कॉन्टैक्ट खोजने के लिए Contacts अनुमति दीजिए, या सीधे नंबर बोलकर डायल करें।",
                            "Please allow Contacts permission to search your contacts, or speak a phone number to dial."
                        ),
                        emotion = HaruState.SAD,
                        requestsContactsPermission = true
                    )
                PhoneActions.CallLookupResult.NotFound ->
                    CommandOutcome.Handled(
                        msg(
                            "कॉन्टैक्ट लिस्ट में \"$callName\" नाम का कोई कॉन्टैक्ट नहीं मिला।",
                            "I couldn't find \"$callName\" in your contacts."
                        ),
                        HaruState.SAD
                    )
            }
        }

        // --- Social Media Interaction (YouTube & Instagram navigation + confirmation-gated comments) ---
        if (has(
                "कमेंट सेक्शन", "कमेंट खोलो", "comment section", "open comments",
                "open comment", "comments kholo", "comment kholo"
            )
        ) {
            if (acc == null) return CommandOutcome.Handled(needAcc, HaruState.SAD)
            return when (val socialResult = acc.openCommentsSection()) {
                MaxAccessibilityService.SocialActionResult.Success ->
                    CommandOutcome.Handled(
                        msg("कमेंट सेक्शन खोल रही हूँ।", "Opening the comments section."),
                        HaruState.HAPPY
                    )
                is MaxAccessibilityService.SocialActionResult.SecurityOrLoginBlocked ->
                    CommandOutcome.Handled(
                        msg(
                            "यहाँ लॉगिन या सुरक्षा सत्यापन (${socialResult.reason}) दिख रहा है। कृपया इसे खुद पूरा करें।",
                            "A login or security verification (${socialResult.reason}) is active. Please complete it manually."
                        ),
                        HaruState.SAD
                    )
                MaxAccessibilityService.SocialActionResult.TargetNotFound ->
                    CommandOutcome.Handled(
                        msg(
                            "स्क्रीन पर कमेंट सेक्शन नहीं मिला। पहले वीडियो खोलिए।",
                            "I couldn't find the comments section on screen. Please open the video first."
                        ),
                        HaruState.SAD
                    )
            }
        }

        if (isBulkOrSpamCommentRequest(t)) {
            return CommandOutcome.Handled(
                msg(
                    "मैं स्पैम या एक साथ कई कमेंट ऑटो-पोस्ट नहीं कर सकती। किसी एक वीडियो के लिए कमेंट तैयार करने को बोलिए।",
                    "I cannot automate mass comments or spam. Ask me to prepare one comment for your review instead."
                ),
                HaruState.SAD
            )
        }

        if (isCommentDraftRequest(t)) {
            val platform = when {
                has("instagram", "insta", "reel", "इंस्टाग्राम", "इंस्टा", "रील") -> "Instagram"
                else -> "YouTube"
            }
            return CommandOutcome.NeedsSocialCommentDraft(
                platform = platform,
                topicHint = command,
                isHindi = hi
            )
        }

        val ytQuery = extractYouTubeSearchQuery(t)
        if (!ytQuery.isNullOrBlank()) {
            return when (val ytRes = PhoneActions.openYouTubeSearchDetailed(ctx, ytQuery, hi)) {
                PhoneActions.LaunchAttemptResult.Launched -> CommandOutcome.Handled(
                    msg("YouTube पर \"$ytQuery\" खोज रही हूँ।", "Searching YouTube for \"$ytQuery\"."),
                    HaruState.HAPPY
                )
                is PhoneActions.LaunchAttemptResult.BlockedInBackground -> CommandOutcome.BackgroundLaunchBlocked(
                    appLabel = ytRes.label,
                    packageName = "com.google.android.youtube",
                    notificationPosted = ytRes.notificationPosted,
                    isLockScreen = ytRes.isLockScreen,
                    reasonDetail = ytRes.reasonDetail,
                    reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = ytRes.label,
                        notificationPosted = ytRes.notificationPosted,
                        isLockScreen = ytRes.isLockScreen,
                        isHindi = hi
                    )
                )
                PhoneActions.LaunchAttemptResult.Failed -> CommandOutcome.Handled(
                    msg("YouTube खोलने में दिक्कत आई।", "I couldn't open YouTube right now."),
                    HaruState.SAD
                )
            }
        }

        val igSection = extractInstagramSectionQuery(t)
        if (igSection != null) {
            return when (val igRes = PhoneActions.openInstagramSectionDetailed(ctx, igSection, hi)) {
                PhoneActions.LaunchAttemptResult.Launched -> CommandOutcome.Handled(
                    msg("Instagram खोल रही हूँ।", "Opening Instagram."),
                    HaruState.HAPPY
                )
                is PhoneActions.LaunchAttemptResult.BlockedInBackground -> CommandOutcome.BackgroundLaunchBlocked(
                    appLabel = igRes.label,
                    packageName = "com.instagram.android",
                    notificationPosted = igRes.notificationPosted,
                    isLockScreen = igRes.isLockScreen,
                    reasonDetail = igRes.reasonDetail,
                    reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = igRes.label,
                        notificationPosted = igRes.notificationPosted,
                        isLockScreen = igRes.isLockScreen,
                        isHindi = hi
                    )
                )
                PhoneActions.LaunchAttemptResult.Failed -> CommandOutcome.Handled(
                    msg("Instagram ऐप नहीं मिला।", "I couldn't open Instagram."),
                    HaruState.SAD
                )
            }
        }

        // --- Media Controls ---
        val mediaAction = when {
            has("pause music", "pause song", "play music", "resume music", "गाना रोको", "गाना चलाओ", "gaana roko", "gaana chalao", "music pause", "music play") ->
                PhoneActions.MediaAction.PLAY_PAUSE
            has("next song", "next track", "अगला गाना", "agla gaana") ->
                PhoneActions.MediaAction.NEXT
            has("previous song", "previous track", "पिछला गाना", "pichla gaana") ->
                PhoneActions.MediaAction.PREVIOUS
            has("stop music", "stop song", "म्यूजिक बंद", "music band") ->
                PhoneActions.MediaAction.STOP
            has("volume up", "increase volume", "आवाज़ बढ़ाओ", "aawaz badhao") ->
                PhoneActions.MediaAction.VOLUME_UP
            has("volume down", "decrease volume", "आवाज़ कम करो", "aawaz kam karo") ->
                PhoneActions.MediaAction.VOLUME_DOWN
            else -> null
        }
        if (mediaAction != null) {
            val ok = PhoneActions.mediaControl(ctx, mediaAction)
            return if (ok) {
                CommandOutcome.Handled(msg("ठीक है, मीडिया कंट्रोल कर दिया।", "Done."), HaruState.HAPPY)
            } else {
                CommandOutcome.Handled(msg("मीडिया कंट्रोल नहीं हो पाया।", "Couldn't control media playback."), HaruState.SAD)
            }
        }

        // --- Direct System Intents (Camera, Settings, Contacts) ---
        if (has(
                "open camera", "launch camera", "start camera",
                "कैमरा खोलो", "कैमरा खोल दो", "कैमरा ओपन करो",
                "camera kholo", "camera khol do", "camera open", "camera open karo"
            )
        ) {
            return launchOutcomeToCommandOutcome(PhoneActions.openCameraDetailed(ctx, hi), hi, "Camera", "कैमरा खोल रही हूँ।", "Opening Camera.")
        }

        if (has(
                "open settings", "open setting", "launch settings", "start settings",
                "सेटिंग खोलो", "सेटिंग्स खोलो", "सेटिंग खोल दो", "सेटिंग्स खोल दो", "सेटिंग ओपन करो",
                "settings खोलो", "settings खोल दो", "setting खोलो",
                "settings kholo", "setting kholo", "settings khol do",
                "settings open", "settings open karo", "setting open karo", "settings open kardo"
            )
        ) {
            return when (val setRes = PhoneActions.openSettingsDetailed(ctx, hi)) {
                PhoneActions.LaunchAttemptResult.Launched ->
                    CommandOutcome.Handled(msg("सेटिंग्स खोल रही हूँ।", "Opening Settings."), HaruState.HAPPY)
                is PhoneActions.LaunchAttemptResult.BlockedInBackground ->
                    CommandOutcome.BackgroundLaunchBlocked(
                        appLabel = setRes.label,
                        packageName = "com.android.settings",
                        notificationPosted = setRes.notificationPosted,
                        isLockScreen = setRes.isLockScreen,
                        reasonDetail = setRes.reasonDetail,
                        reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                            appLabel = setRes.label,
                            notificationPosted = setRes.notificationPosted,
                            isLockScreen = setRes.isLockScreen,
                            isHindi = hi
                        )
                    )
                PhoneActions.LaunchAttemptResult.Failed ->
                    CommandOutcome.Handled(msg("सेटिंग्स नहीं खुल पाई।", "I couldn't open Settings."), HaruState.SAD)
            }
        }

        if (has(
                "open contacts", "launch contacts",
                "कॉन्टैक्ट खोलो", "कॉन्टैक्ट्स खोलो", "कॉन्टैक्ट्स खोल दो",
                "contacts kholo", "contacts open", "contacts open karo"
            )
        ) {
            return launchOutcomeToCommandOutcome(PhoneActions.openContactsDetailed(ctx, hi), hi, "Contacts", "कॉन्टैक्ट्स खोल रही हूँ।", "Opening Contacts.")
        }

        // --- Explicit Play Store Install / Download Request ---
        val playStoreQuery = extractPlayStoreInstallQuery(t)
        if (!playStoreQuery.isNullOrBlank()) {
            // If already installed and launchable, open it directly; otherwise open Play Store only when appropriate
            val installedCheck = UniversalAppLauncher.matchApps(
                playStoreQuery,
                UniversalAppLauncher.discoverLaunchableApps(ctx)
            )
            if (installedCheck is UniversalAppLauncher.MatchDecision.ExactOrBest && installedCheck.app.isEnabled) {
                when (val directLaunch = UniversalAppLauncher.launchInstalledApp(ctx, installedCheck.app, hi)) {
                    is UniversalAppLauncher.LaunchOutcome.Launched ->
                        return CommandOutcome.Handled(
                            msg("${directLaunch.appLabel} पहले से इंस्टॉल है — खोल रही हूँ।", "${directLaunch.appLabel} is already installed — opening it."),
                            HaruState.HAPPY
                        )
                    is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction ->
                        return CommandOutcome.BackgroundLaunchBlocked(
                            appLabel = directLaunch.appLabel,
                            packageName = directLaunch.packageName,
                            notificationPosted = directLaunch.notificationPosted,
                            isLockScreen = directLaunch.isLockScreen,
                            reasonDetail = directLaunch.reasonDetail,
                            reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                                appLabel = directLaunch.appLabel,
                                notificationPosted = directLaunch.notificationPosted,
                                isLockScreen = directLaunch.isLockScreen,
                                isHindi = hi
                            )
                        )
                    else -> Unit
                }
            }
            return when (val storeRes = PhoneActions.openPlayStoreForAppDetailed(ctx, playStoreQuery, hi)) {
                PhoneActions.LaunchAttemptResult.Launched -> CommandOutcome.Handled(
                    msg("Play Store पर \"$playStoreQuery\" खोल रही हूँ।", "Opening \"$playStoreQuery\" on Google Play Store."),
                    HaruState.HAPPY
                )
                is PhoneActions.LaunchAttemptResult.BlockedInBackground -> CommandOutcome.BackgroundLaunchBlocked(
                    appLabel = storeRes.label,
                    packageName = "com.android.vending",
                    notificationPosted = storeRes.notificationPosted,
                    isLockScreen = storeRes.isLockScreen,
                    reasonDetail = storeRes.reasonDetail,
                    reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = storeRes.label,
                        notificationPosted = storeRes.notificationPosted,
                        isLockScreen = storeRes.isLockScreen,
                        isHindi = hi
                    )
                )
                PhoneActions.LaunchAttemptResult.Failed -> CommandOutcome.Handled(
                    msg("इस डिवाइस पर Play Store उपलब्ध नहीं मिला।", "Google Play Store is not available on this device."),
                    HaruState.SAD
                )
            }
        }

        // --- Screen actions (need Accessibility) ---
        if (has("लाइक कर", "लाइक करो", "वीडियो लाइक", "like kar", "like this", "like the video", "like it")) {
            if (acc == null) return CommandOutcome.Handled(needAcc, HaruState.SAD)
            return if (acc.clickByLabel("like", "लाइक")) {
                CommandOutcome.Handled(msg("लाइक कर दिया।", "Liked."), HaruState.HAPPY)
            } else {
                CommandOutcome.Handled(msg("लाइक का बटन नहीं मिला।", "I couldn't find the like button."), HaruState.SAD)
            }
        }
        if (has("अगला वीडियो", "अगली वीडियो", "next video", "स्क्रॉल", "scroll")) {
            if (acc == null) return CommandOutcome.Handled(needAcc, HaruState.SAD)
            acc.swipeUp()
            return CommandOutcome.Handled(msg("ठीक है।", "Okay."), HaruState.HAPPY)
        }
        if (has("पीछे जाओ", "वापस जाओ", "go back")) {
            if (acc == null) return CommandOutcome.Handled(needAcc, HaruState.SAD)
            acc.back()
            return CommandOutcome.Handled(msg("ठीक है।", "Okay."), HaruState.IDLE)
        }
        if (has("होम स्क्रीन", "go home", "home screen")) {
            if (acc == null) return CommandOutcome.Handled(needAcc, HaruState.SAD)
            acc.home()
            return CommandOutcome.Handled(msg("ठीक है।", "Okay."), HaruState.IDLE)
        }

        // --- Open Installed App (Universal Android 8-16+ PackageManager discovery) ---
        val appName = extractAppToOpen(t)
        if (!appName.isNullOrBlank()) {
            when (val launchOutcome = PhoneActions.openAppDetailed(ctx, appName, hi)) {
                is UniversalAppLauncher.LaunchOutcome.Launched -> {
                    return CommandOutcome.Handled(
                        msg("${launchOutcome.appLabel} खोल रही हूँ।", "Opening ${launchOutcome.appLabel}."),
                        HaruState.HAPPY
                    )
                }
                is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction -> {
                    return CommandOutcome.BackgroundLaunchBlocked(
                        appLabel = launchOutcome.appLabel,
                        packageName = launchOutcome.packageName,
                        notificationPosted = launchOutcome.notificationPosted,
                        isLockScreen = launchOutcome.isLockScreen,
                        reasonDetail = launchOutcome.reasonDetail,
                        reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                            appLabel = launchOutcome.appLabel,
                            notificationPosted = launchOutcome.notificationPosted,
                            isLockScreen = launchOutcome.isLockScreen,
                            isHindi = hi
                        )
                    )
                }
                is UniversalAppLauncher.LaunchOutcome.Ambiguous -> {
                    val names = launchOutcome.choices.joinToString(", ") { it.label }
                    return CommandOutcome.NeedsAppDisambiguation(
                        choices = launchOutcome.choices,
                        prompt = msg(
                            "आपके फोन में एक से ज़्यादा मिलते-जुलते ऐप हैं: $names। आप इनमें से कौन सा खोलना चाहते हैं?",
                            "I found multiple matching apps: $names. Which one would you like to open?"
                        )
                    )
                }
                is UniversalAppLauncher.LaunchOutcome.Disabled -> {
                    return CommandOutcome.Handled(
                        reply = msg(
                            "यह ऐप (${launchOutcome.appLabel}) आपके फोन में बंद (disabled) है।",
                            "${launchOutcome.appLabel} is disabled on your phone."
                        ),
                        emotion = HaruState.SAD,
                        disabledPackageName = launchOutcome.packageName.takeIf { it.isNotBlank() }
                    )
                }
                is UniversalAppLauncher.LaunchOutcome.NoLauncherActivity -> {
                    return CommandOutcome.Handled(
                        msg(
                            "${launchOutcome.appLabel} ऐप को सीधे खोलने के लिए कोई launcher स्क्रीन नहीं मिली।",
                            "${launchOutcome.appLabel} doesn't have a launchable screen."
                        ),
                        HaruState.SAD
                    )
                }
                is UniversalAppLauncher.LaunchOutcome.LaunchFailed -> {
                    return CommandOutcome.Handled(
                        msg(
                            "${launchOutcome.appLabel} ऐप खोलने में दिक्कत आई।",
                            "I couldn't open ${launchOutcome.appLabel}."
                        ),
                        HaruState.SAD
                    )
                }
                is UniversalAppLauncher.LaunchOutcome.NotInstalled -> {
                    if (UniversalAppLauncher.isLikelyNonAppSentence(appName)) {
                        return CommandOutcome.NotACommand
                    }
                    return CommandOutcome.Handled(
                        reply = msg(
                            "यह ऐप आपके फोन में इंस्टॉल नहीं है।",
                            "$appName is not installed on your phone."
                        ),
                        emotion = HaruState.SAD,
                        playStoreFallbackQuery = appName
                    )
                }
            }
        }

        return CommandOutcome.NotACommand
    }

    private fun launchOutcomeToCommandOutcome(
        launchOutcome: UniversalAppLauncher.LaunchOutcome,
        isHindi: Boolean,
        fallbackLabel: String,
        okHi: String,
        okEn: String
    ): CommandOutcome {
        return when (launchOutcome) {
            is UniversalAppLauncher.LaunchOutcome.Launched ->
                CommandOutcome.Handled(if (isHindi) okHi else okEn, HaruState.HAPPY)
            is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction ->
                CommandOutcome.BackgroundLaunchBlocked(
                    appLabel = launchOutcome.appLabel,
                    packageName = launchOutcome.packageName,
                    notificationPosted = launchOutcome.notificationPosted,
                    isLockScreen = launchOutcome.isLockScreen,
                    reasonDetail = launchOutcome.reasonDetail,
                    reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = launchOutcome.appLabel,
                        notificationPosted = launchOutcome.notificationPosted,
                        isLockScreen = launchOutcome.isLockScreen,
                        isHindi = isHindi
                    )
                )
            else ->
                CommandOutcome.Handled(
                    if (isHindi) "$fallbackLabel ऐप नहीं मिला।" else "I couldn't open $fallbackLabel.",
                    HaruState.SAD
                )
        }
    }

    internal fun extractCallTarget(lower: String): String? {
        val cleaned = lower.trim().lowercase().trimEnd('.', '?', '!', '।', ',')
        if (cleaned.isBlank()) return null

        val nonCallTokens = setOf(
            "खोलो", "खोलें", "खोलिए", "खोलिये", "खोल दो", "खोल दे", "चलाओ", "चलाएं", "चला दो",
            "ओपन", "स्टार्ट", "बंद",
            "kholo", "khol", "kholna", "open", "launch", "start", "chalao", "chalu",
            "setting", "settings", "सेटिंग", "सेटिंग्स", "info", "information", "status",
            "battery", "control", "band", "history", "log", "logs"
        )
        val tokenized = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokenized.any { it in nonCallTokens }) {
            // Do not treat app-opening or system phrases (e.g. "phone kholo", "phone info") as contact calls
            if (tokenized.firstOrNull() in setOf("phone", "फोन", "फ़ोन", "dialer", "डायलर", "call", "कॉल") ||
                tokenized.lastOrNull() in nonCallTokens
            ) {
                return null
            }
        }

        val nonContactTargets = setOf(
            "yes", "yeah", "yep", "ok", "okay", "confirm", "do", "it", "please", "pls", "plz",
            "haan", "ha", "हाँ", "हां", "जी", "ठीक", "है", "कृपया", "ज़रा", "जरा",
            "direct", "directly", "seedhe", "seedha", "सीधे", "सीधा", "डायरेक्ट",
            "now", "abhi", "अभी", "dial", "डायल", "them", "him", "her", "use", "unhe",
            "inko", "unko", "उसे", "इनको", "उनको", "karo", "kar", "करो", "कर"
        )

        val patterns = listOf(
            Regex("^(.+?)\\s*(?:को|पर|पे|ko|par|pe)\\s*(?:कॉल|फोन|फ़ोन|डायल|call|phone|dial)(?:\\s*(?:करो|करें|करना|कर दो|करिए|कीजिए|करदे|कर|लगाओ|लगाएं|लगा दो|लगाइए|लगा|मिलाओ|karo|karna|kar do|kardo|kar|lagao|laga do|milaao|kijiye))?$"),
            Regex("^(.+?)\\s+(?:का\\s*नंबर|नंबर|ka\\s*number|number)\\s+(?:कॉल|फोन|फ़ोन|डायल|लगाओ|मिलाओ|call|phone|dial)(?:\\s+(?:करो|कर दो|लगाओ|karo|kar do|lagao|kar))?$"),
            Regex("^(.+?)\\s+(?:कॉल|फोन|फ़ोन|डायल|call|phone|dial)\\s+(?:करो|करें|करना|कर दो|करिए|कीजिए|करदे|कर|लगाओ|लगाएं|लगा दो|लगाइए|लगा|मिलाओ|karo|karna|kar do|kardo|kar|lagao|laga do|milaao|kijiye)$"),
            Regex("^(?:कॉल|फोन|फ़ोन|डायल)\\s*(?:लगाओ|करो|कीजिए|करें|मिलाओ|कर दो|कर)?\\s+(.+)$"),
            Regex("^(?:make\\s+a\\s+)?(?:call|phone|dial)(?:\\s+(?:karo|kar do|kardo|lagao|laga do|kar|to))?\\s+(.+)$")
        )
        for (p in patterns) {
            val rawMatch = p.find(cleaned)?.groupValues?.getOrNull(1)?.trim()
                ?.removeSuffix(" का नंबर")
                ?.removeSuffix(" नंबर")
                ?.removeSuffix(" number")
                ?.removeSuffix(" on phone")
                ?.removeSuffix(" on mobile")
                ?.removeSuffix(" को")
                ?.removeSuffix(" पर")
                ?.removeSuffix(" पे")
                ?.removeSuffix(" ko")
                ?.removeSuffix(" par")
                ?.removeSuffix(" pe")
                ?.removePrefix("to ")
                ?.removePrefix("karo ")
                ?.removePrefix("lagao ")
                ?.removePrefix("करो ")
                ?.removePrefix("लगाओ ")
                ?.trim()
                ?: continue
            val candidate = rawMatch.split(Regex("\\s+"))
                .filter { it.isNotBlank() && it !in nonContactTargets }
                .joinToString(" ")
            if (candidate.isNotBlank() && candidate !in nonCallTokens) return candidate
        }
        return null
    }

    internal fun extractYouTubeSearchQuery(lower: String): String? {
        val patterns = listOf(
            Regex("(?:youtube|यूट्यूब)\\s*(?:पर|पे|par|pe)\\s+(.+?)\\s+(?:सर्च करो|सर्च|खोजो|चलाओ|दिखाओ|खोलो|play|search|open|video|videos|gaana)$"),
            Regex("(?:youtube|यूट्यूब)\\s*(?:पर|पे|par|pe)\\s+(.+)"),
            Regex("(?:search|play|find|open)\\s+(.+?)\\s+(?:on|in)\\s+youtube$")
        )
        for (p in patterns) {
            val match = p.find(lower)?.groupValues?.getOrNull(1)?.trim()
            if (!match.isNullOrBlank()) {
                val cleaned = match.removePrefix("video").removePrefix("videos").trim()
                if (cleaned.isNotBlank() && cleaned !in setOf("app", "ऐप")) return cleaned
            }
        }
        return null
    }

    internal fun extractInstagramSectionQuery(lower: String): String? {
        val patterns = listOf(
            Regex("(?:instagram|insta|इंस्टाग्राम|इंस्टा)\\s*(?:पर|पे|par|pe)\\s+(.+?)(?:\\s+(?:खोलो|चलाओ|दिखाओ|open|kholo))?$"),
            Regex("(?:open|play)\\s+instagram\\s+(reels?)")
        )
        for (p in patterns) {
            val match = p.find(lower)?.groupValues?.getOrNull(1)?.trim()
            if (!match.isNullOrBlank()) return match
        }
        return null
    }

    internal fun isCommentDraftRequest(lower: String): Boolean {
        val triggers = listOf(
            "write a comment", "prepare a comment", "draft a comment", "suggest a comment",
            "comment likho", "comment banao", "comment draft", "comment suggest", "comment ready",
            "कमेंट लिखो", "कमेंट बनाओ", "कमेंट तैयार", "कमेंट ड्राफ्ट", "अच्छा कमेंट"
        )
        return triggers.any { lower.contains(it) }
    }

    internal fun isBulkOrSpamCommentRequest(lower: String): Boolean {
        val bulkMarkers = listOf(
            "spam", "mass comment", "auto comment", "all videos", "every video", "multiple comments",
            "स्पैम", "हर वीडियो", "सभी वीडियो", "लगातार कमेंट", "10 कमेंट", "100 कमेंट"
        )
        return bulkMarkers.any { lower.contains(it) }
    }

    internal fun isInstalledAppsListRequest(lower: String): Boolean {
        val exactOrContains = listOf(
            "installed apps", "installed app list", "installed apps list",
            "show installed apps", "list installed apps", "list of installed apps",
            "what apps are installed", "which apps are installed", "show my apps",
            "list my apps", "all installed apps", "list apps",
            "कौन-कौन से ऐप", "कौन कौन से ऐप", "कौन से ऐप इंस्टॉल", "कौन से एप इंस्टॉल",
            "इंस्टॉल किए गए ऐप", "इंस्टॉल किए हुए ऐप", "इंस्टॉल्ड ऐप", "इंस्टॉल्ड ऐप्स",
            "ऐप्स की लिस्ट", "ऐप की लिस्ट", "ऐप्स की सूची", "ऐप की सूची", "ऐप दिखाओ", "ऐप्स दिखाओ",
            "app ki list", "apps ki list", "installed app dikhao", "installed apps dikhao",
            "kaun kaun se app", "kaun se app install", "phone me kaun se app", "phone mein kaun se app"
        )
        return exactOrContains.any { lower.contains(it) }
    }

    internal fun extractInstalledAppSearchQuery(lower: String): String? {
        val patterns = listOf(
            Regex("^(?:search|find)\\s+(?:installed\\s+)?apps?\\s+(?:for|named)?\\s*(.+)$"),
            Regex("^(?:ऐप|ऐप्स)\\s+(?:खोजो|ढूंढो|सर्च करो)\\s+(.+)$")
        )
        for (p in patterns) {
            val q = p.find(lower)?.groupValues?.getOrNull(1)?.trim()
            if (!q.isNullOrBlank()) return q
        }
        return null
    }

    internal fun extractPlayStoreInstallQuery(lower: String): String? {
        val normalized = lower.trim().lowercase().trimEnd('.', '?', '!', '।', ',')
            .replace(Regex("^(?:can you |could you |please |pls |plz |कृपया |ज़रा |जरा )+"), "")
            .trim()
        val patterns = listOf(
            Regex("^(?:install|download|get)\\s+(.+?)(?:\\s+(?:from|on|in)\\s+(?:google\\s+)?play\\s*store)?$"),
            Regex("^(.+?)\\s+(?:install|download)\\s*(?:karo|kar do|kardo|kar|करो|कर दो|करें)$"),
            Regex("^(?:इन्स्टॉल|इंस्टॉल|डाउनलोड)\\s+(?:करो|कर दो|करें)?\\s*(.+)$"),
            Regex("^(?:search|find|open|install|download)\\s+(.+?)\\s+(?:on|in|from)\\s+(?:google\\s+)?play\\s*store$"),
            Regex("^(?:play\\s*store|प्ले\\s*स्टोर)\\s+(?:पर|पे|में|से|par|pe|mein|me|se)\\s+(.+?)(?:\\s+(?:खोलो|खोजो|दिखाओ|डाउनलोड\\s*करो|डाउनलोड\\s*कर\\s*दो|डाउनलोड|इंस्टॉल\\s*करो|इंस्टॉल\\s*कर\\s*दो|इंस्टॉल|इन्स्टॉल\\s*करो|open|search|download|install))?$")
        )
        for (p in patterns) {
            val rawMatch = p.find(normalized)?.groupValues?.getOrNull(1)?.trim()
            if (!rawMatch.isNullOrBlank()) {
                val stripped = UniversalAppLauncher.cleanSpokenAppName(rawMatch)
                if (stripped.isNotBlank() && !UniversalAppLauncher.isLikelyNonAppSentence(stripped)) {
                    return stripped
                }
            }
        }
        return null
    }

    internal fun extractAppToOpen(lower: String): String? {
        val cleanedInput = lower.trim().lowercase().trimEnd('.', '?', '!', '।', ',')
            .replace(Regex("^(?:can you|could you|would you|please|pls|plz|कृपया|ज़रा|जरा)\\s+"), "")
            .replace(Regex("^(?:please|pls|plz|कृपया|ज़रा|जरा)\\s+"), "")
            .replace(Regex("\\s+(?:for me|please|pls|plz|now|abhi|कृपया|ना|अभी)$"), "")
            .trim()
        val patterns = listOf(
            Regex("^(.+?)\\s+(?:खोलो|खोलें|खोलिए|खोलिये|खोल दो|खोल दे|खोल दीजिए|खोल दीजिये|खोलना है|खोल|चलाओ|चलाएं|चला दो|चला दे|चला दीजिए|चालू करो|चालू कर दो|चालू कर|ओपन करो|ओपन करें|ओपन कर दो|ओपन करदे|ओपन कर|ओपन|ऑन करो|ऑन कर दो|ऑन कर|स्टार्ट करो|स्टार्ट कर दो|स्टार्ट कर|स्टार्ट|लॉन्च करो|लॉन्च कर दो|लॉन्च कर|kholo|khol do|khol de|kholiye|khol|chala do|chala de|chalao|chalu karo|chalu kardo|chalu kar do|chalu kar|open karo|open kar do|open kardo|open kijiye|open kar|open करो|open कर दो|open कर|start karo|start kardo|start kar do|start kar|start करो|launch karo|launch kardo|launch kar do|launch kar|launch करो|on karo|on kardo|on kar do|on kar)$"),
            Regex("^(?:open karo|open kar do|open kardo|open kar|open kijiye|kholo|kholiye|khol do|khol de|chalu karo|chalu kar do|chalu kar|chalao|chala do|launch karo|launch kar do|launch kar|start karo|start kar do|start kar|open|launch|start|खोलो|खोलें|खोलिए|खोलिये|खोल दो|खोल दे|चलाओ|चलाएं|चला दो|ओपन करो|ओपन कर दो|ओपन कर|ओपन|चालू करो|चालू कर दो|स्टार्ट करो|लॉन्च करो)\\s+(.+)$"),
            Regex("^([\\p{L}\\p{N}&+'._-]+(?:\\s+[\\p{L}\\p{N}&+'._-]+){0,2})\\s+(?:open|launch|start)$")
        )
        for ((index, p) in patterns.withIndex()) {
            val rawMatch = p.find(cleanedInput)?.groupValues?.getOrNull(1)?.trim()
            if (!rawMatch.isNullOrBlank()) {
                if (index == 2 && Regex("^(?:is|are|was|were|will|can|could|would|should|did|do|does|what|when|where|why|how)\\b")
                        .containsMatchIn(rawMatch)
                ) {
                    continue
                }
                val stripped = UniversalAppLauncher.cleanSpokenAppName(rawMatch)
                if (stripped.isNotBlank()) return stripped
            }
        }
        return null
    }

    /**
     * Parses alarm expressions like "7 am", "7:30 pm", "18:45", "सुबह 6 बजे", "शाम 7:15".
     */
    internal fun parseAlarmTime(lower: String): Pair<Int, Int>? {
        val match = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?").find(lower)
            ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val meridiem = match.groupValues[3].replace(".", "")

        val isEvening = meridiem == "pm" || lower.contains("शाम") || lower.contains("रात") ||
            lower.contains("shaam") || lower.contains("raat")
        val isMorning = meridiem == "am" || lower.contains("सुबह") || lower.contains("subah")

        if (isEvening && hour in 1..11) {
            hour += 12
        } else if (isMorning && hour == 12) {
            hour = 0
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    private fun isHinglish(lower: String): Boolean {
        val padded = " $lower "
        return listOf(
            " kholo ", " khol ", " kholna ", " karo ", " kardo ", " kar ", " kijiye ", " batao ", " mujhe ",
            " lagao ", " chalu ", " band ", " sunao ", " padho ", " badhao ",
            " kam ", " roko ", " chalao ", " ko ", " par ", " likho ",
            " mera ", " meri ", " mere ", " naam ", " kya ", " hai ", " tumhe ",
            " bulao ", " bulaate ", " bulati ", " yaad ", " rakhna ", " rakho ",
            " dost ", " behan ", " bhai ", " bataya ", " badalkar "
        ).any { padded.contains(it) }
    }
}
