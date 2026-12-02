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
            val emotion: HaruState = HaruState.HAPPY
        ) : CommandOutcome

        data class NeedsCallConfirmation(
            val displayName: String,
            val number: String,
            val prompt: String
        ) : CommandOutcome

        data class NeedsAppDisambiguation(
            val choices: List<UniversalAppLauncher.AppChoice>,
            val prompt: String
        ) : CommandOutcome

        data class NeedsNotificationAccess(val prompt: String) : CommandOutcome
        data class Greeting(val cleanText: String) : CommandOutcome
        data object NotACommand : CommandOutcome
    }

    private val WAKE_PREFIX_REGEX = Regex(
        "^(?:(?:hey|hi|hii|ok|okay|hello|हे|हाय|हेलो|हैलो|ओके|सुनो|अरे)\\s+)?(?:max|मैक्स|मेक्स|मैक्क्स|macs|mex|macks)[,\\s:।-]+",
        RegexOption.IGNORE_CASE
    )
    private val WAKE_SUFFIX_REGEX = Regex(
        "[,\\s]+(?:max|मैक्स|मेक्स|मैक्क्स|macs|mex|macks)\\s*([.?!।]*)$",
        RegexOption.IGNORE_CASE
    )

    fun stripLeadingWakePhrase(raw: String): String {
        val trimmed = raw.trim()
        val withoutPrefix = WAKE_PREFIX_REGEX.replaceFirst(trimmed, "").trim()
        return WAKE_SUFFIX_REGEX.replace(withoutPrefix, "$1").trim()
    }

    fun handle(
        ctx: Context,
        raw: String,
        nowTime: LocalTime = LocalTime.now(),
        nowDate: LocalDate = LocalDate.now()
    ): CommandOutcome {
        val command = stripLeadingWakePhrase(raw)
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
                val ok = PhoneActions.setAlarm(ctx, hour, minute, "MAX Alarm")
                return if (ok) {
                    val timeLabel = String.format(Locale.ENGLISH, "%02d:%02d", hour, minute)
                    CommandOutcome.Handled(
                        msg("$timeLabel का अलार्म सेट कर रही हूँ।", "Setting an alarm for $timeLabel."),
                        HaruState.HAPPY
                    )
                } else {
                    CommandOutcome.Handled(
                        msg("अलार्म सेट करने में दिक्कत आई।", "I couldn't open the clock app to set that alarm."),
                        HaruState.SAD
                    )
                }
            }
        }

        // --- Calls (answer / end / confirmation-gated outgoing call) ---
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
                is PhoneActions.CallLookupResult.Ready ->
                    CommandOutcome.NeedsCallConfirmation(
                        displayName = lookup.displayName,
                        number = lookup.number,
                        prompt = msg(
                            "क्या मैं ${lookup.displayName} (${lookup.number}) को कॉल करूँ? हाँ बोलिए या बटन दबाइए।",
                            "Do you want me to call ${lookup.displayName} at ${lookup.number}? Please confirm."
                        )
                    )
                PhoneActions.CallLookupResult.NoPermission ->
                    CommandOutcome.Handled(
                        msg("कॉल या कॉन्टैक्ट की अनुमति दीजिए।", "Please allow call and contacts permissions."),
                        HaruState.SAD
                    )
                PhoneActions.CallLookupResult.NotFound ->
                    CommandOutcome.Handled(
                        msg("कॉन्टैक्ट में $callName नहीं मिला।", "I couldn't find $callName in your contacts."),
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
        if (has("open camera", "कैमरा खोलो", "camera kholo", "camera open")) {
            return if (PhoneActions.openCamera(ctx)) {
                CommandOutcome.Handled(msg("कैमरा खोल रही हूँ।", "Opening Camera."), HaruState.HAPPY)
            } else {
                CommandOutcome.Handled(msg("कैमरा ऐप नहीं मिला।", "I couldn't open the Camera."), HaruState.SAD)
            }
        }

        if (has("open settings", "सेटिंग खोलो", "सेटिंग्स खोलो", "settings kholo", "setting kholo", "settings open")) {
            return if (PhoneActions.openSettings(ctx)) {
                CommandOutcome.Handled(msg("सेटिंग्स खोल रही हूँ।", "Opening Settings."), HaruState.HAPPY)
            } else {
                CommandOutcome.Handled(msg("सेटिंग्स नहीं खुल पाई।", "I couldn't open Settings."), HaruState.SAD)
            }
        }

        if (has("open contacts", "कॉन्टैक्ट खोलो", "कॉन्टैक्ट्स खोलो", "contacts kholo", "contacts open")) {
            return if (PhoneActions.openContacts(ctx)) {
                CommandOutcome.Handled(msg("कॉन्टैक्ट्स खोल रही हूँ।", "Opening Contacts."), HaruState.HAPPY)
            } else {
                CommandOutcome.Handled(msg("कॉन्टैक्ट्स ऐप नहीं मिला।", "I couldn't open Contacts."), HaruState.SAD)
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

        // --- Open Installed App (Universal Android 11-15 PackageManager discovery) ---
        val appName = extractAppToOpen(t)
        if (!appName.isNullOrBlank()) {
            when (val launchOutcome = PhoneActions.openAppDetailed(ctx, appName)) {
                is UniversalAppLauncher.LaunchOutcome.Launched -> {
                    return CommandOutcome.Handled(
                        msg("${launchOutcome.appLabel} खोल रही हूँ।", "Opening ${launchOutcome.appLabel}."),
                        HaruState.HAPPY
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
                        msg(
                            "यह ऐप (${launchOutcome.appLabel}) आपके फोन में बंद (disabled) है।",
                            "${launchOutcome.appLabel} is disabled on your phone."
                        ),
                        HaruState.SAD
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
                        msg(
                            "यह ऐप आपके फोन में इंस्टॉल नहीं है।",
                            "$appName is not installed on your phone."
                        ),
                        HaruState.SAD
                    )
                }
            }
        }

        return CommandOutcome.NotACommand
    }

    internal fun extractCallTarget(lower: String): String? {
        val patterns = listOf(
            Regex("(.+?)\\s*को\\s*(?:कॉल|फोन|फ़ोन|call)(?:\\s*(?:करो|लगाओ|लगाइए|करिए))?"),
            Regex("(.+?)\\s+ko\\s+(?:call|phone)(?:\\s+(?:karo|lagao))?"),
            Regex("(?:call|phone)\\s+(.+)")
        )
        for (p in patterns) {
            val match = p.find(lower)?.groupValues?.getOrNull(1)?.trim()
            if (!match.isNullOrBlank()) return match
        }
        return null
    }

    internal fun extractAppToOpen(lower: String): String? {
        val cleanedInput = lower.trim().trimEnd('.', '?', '!', '।')
            .replace(Regex("^(?:please|pls|plz|कृपया|ज़रा|जरा)\\s+"), "")
            .replace(Regex("\\s+(?:please|pls|plz|कृपया|ना)$"), "")
            .trim()
        val patterns = listOf(
            Regex("^(.+?)\\s+(?:खोलो|खोल दो|खोलिए|खोल दीजिए|खोलना है|खोल|चलाओ|चला दो|चालू करो|चालू कर दो|ओपन करो|ओपन कर दो|ओपन|स्टार्ट करो|स्टार्ट|kholo|khol do|kholiye|khol|chala do|chalao|chalu karo|open karo|open kar do|open करो|open कर दो|start karo|start करो|launch karo|launch करो|on karo)$"),
            Regex("^(?:open|launch|start|खोलो|खोलिए|खोल दो|चलाओ)\\s+(.+)$")
        )
        for (p in patterns) {
            val match = p.find(cleanedInput)?.groupValues?.getOrNull(1)?.trim()
                ?.removeSuffix(" ऐप")
                ?.removeSuffix(" app")
                ?.trim()
            if (!match.isNullOrBlank()) return match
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
            " kholo ", " karo ", " batao ", " mujhe ", " lagao ",
            " sunao ", " padho ", " badhao ", " kam ", " roko ", " chalao ", " ko "
        ).any { padded.contains(it) }
    }
}
