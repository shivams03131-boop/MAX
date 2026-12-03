package com.max.assistant

import android.content.Context
import android.os.Build

/**
 * Local Hindi, English, and Hinglish device-control command parser & executor.
 * Keeps hardware/system actions completely independent of Gemini and enforces honest feedback.
 */
object DeviceCommandParser {

    enum class ConfirmedActionType {
        DISABLE_WIFI_LEGACY,
        DISABLE_BLUETOOTH_LEGACY,
        ENABLE_DND
    }

    fun tryHandle(
        ctx: Context,
        normalizedCommand: String,
        isHindi: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): CommandRouter.CommandOutcome? {
        val t = normalizedCommand
        fun has(vararg k: String) = k.any { t.contains(it) }
        fun msg(h: String, e: String) = if (isHindi) h else e

        // --- 0. Open MAX Device Control Dashboard ---
        if (has(
                "device control", "device controls", "phone control", "control panel",
                "डिवाइस कंट्रोल", "फ़ोन कंट्रोल", "फोन कंट्रोल"
            )
        ) {
            return CommandRouter.CommandOutcome.OpenDeviceControlScreen(
                msg("डिवाइस कंट्रोल स्क्रीन खोल रही हूँ।", "Opening the Device Control panel.")
            )
        }

        // --- 1. Torch / Flashlight ---
        if (has("torch", "flashlight", "flash light", "टॉर्च", "फ्लैशलाइट", "फ्लैश लाइट", "बत्ती")) {
            val turnOff = has("off", "band", "बंद", "disable", "बुझा")
            val turnOn = !turnOff && has("on", "chalu", "चालू", "ऑन", "start", "enable", "जला")
            if (turnOn || turnOff) {
                return outcomeToRouter(DeviceControlManager.setTorch(ctx, turnOn, isHindi))
            }
        }

        // --- 2. Mobile Hotspot ---
        if (has("hotspot", "हॉटस्पॉट", "tether", "tethering")) {
            return outcomeToRouter(DeviceControlManager.handleHotspotCommand(ctx, isHindi))
        }

        // --- 3. Wi-Fi & Internet Panel ---
        if (has("wifi", "wi-fi", "wi fi", "वाईफाई", "वाई-फाई", "वाई फाई")) {
            if (has("status", "स्टेटस", "चल रहा", "चालू है क्या", "on hai kya")) {
                return CommandRouter.CommandOutcome.Handled(
                    DeviceControlManager.formatNetworkReply(ctx, isHindi),
                    HaruState.IDLE
                )
            }
            if (has("setting", "settings", "सेटिंग", "सेटिंग्स", "panel", "पैनल")) {
                return openSettingsWithReply(
                    ctx,
                    DeviceControlManager.SettingsTarget.WIFI,
                    msg("Wi-Fi सेटिंग्स खोल रही हूँ।", "Opening Wi-Fi settings."),
                    msg("Wi-Fi सेटिंग्स नहीं खुल पाई।", "Couldn't open Wi-Fi settings.")
                )
            }
            val turnOff = has("off", "band", "बंद", "disable", "ऑफ")
            val turnOn = !turnOff && has("on", "chalu", "चालू", "ऑन", "enable", "कनेक्ट")
            if (turnOff && sdkInt < Build.VERSION_CODES.Q) {
                return CommandRouter.CommandOutcome.NeedsDeviceConfirmation(
                    actionType = ConfirmedActionType.DISABLE_WIFI_LEGACY,
                    title = msg("Wi-Fi बंद करें?", "Turn off Wi-Fi?"),
                    prompt = msg(
                        "Wi-Fi बंद करने से इंटरनेट कनेक्शन कट जाएगा। क्या मैं Wi-Fi बंद कर दूँ? हाँ बोलिए या कन्फर्म दबाइए।",
                        "Turning off Wi-Fi will disconnect internet access. Should I turn Wi-Fi off?"
                    )
                )
            }
            if (turnOn || turnOff) {
                return outcomeToRouter(DeviceControlManager.setWifiEnabled(ctx, turnOn, isHindi, sdkInt))
            }
        }

        // --- 4. Bluetooth ---
        if (has("bluetooth", "ब्लूटूथ", "ब्लुटूथ")) {
            if (has("setting", "settings", "सेटिंग", "सेटिंग्स")) {
                return openSettingsWithReply(
                    ctx,
                    DeviceControlManager.SettingsTarget.BLUETOOTH,
                    msg("Bluetooth सेटिंग्स खोल रही हूँ।", "Opening Bluetooth settings."),
                    msg("Bluetooth सेटिंग्स नहीं खुल पाई।", "Couldn't open Bluetooth settings.")
                )
            }
            val turnOff = has("off", "band", "बंद", "disable", "ऑफ")
            val turnOn = !turnOff && has("on", "chalu", "चालू", "ऑन", "enable")
            if (turnOff) {
                if (sdkInt < Build.VERSION_CODES.TIRAMISU &&
                    DeviceControlManager.hasBluetoothConnectPermission(ctx, sdkInt) &&
                    DeviceControlManager.isBluetoothSupported(ctx)
                ) {
                    return CommandRouter.CommandOutcome.NeedsDeviceConfirmation(
                        actionType = ConfirmedActionType.DISABLE_BLUETOOTH_LEGACY,
                        title = msg("Bluetooth बंद करें?", "Turn off Bluetooth?"),
                        prompt = msg(
                            "Bluetooth बंद करने से जुड़े हुए हेडफ़ोन या डिवाइस डिस्कनेक्ट हो सकते हैं। क्या मैं Bluetooth बंद कर दूँ?",
                            "Disabling Bluetooth may disconnect paired audio devices. Should I turn Bluetooth off?"
                        )
                    )
                }
                return outcomeToRouter(DeviceControlManager.setBluetoothEnabled(ctx, false, isHindi, sdkInt))
            }
            if (turnOn) {
                return outcomeToRouter(DeviceControlManager.setBluetoothEnabled(ctx, true, isHindi, sdkInt))
            }
        }

        // --- 5. Do Not Disturb ---
        if (has("do not disturb", "dnd", "डू नॉट डिस्टर्ब", "डीएनडी")) {
            val turnOff = has("off", "band", "बंद", "disable", "हटाओ")
            val turnOn = !turnOff && has("on", "chalu", "चालू", "ऑन", "enable", "लगाओ")
            if (turnOff) {
                return outcomeToRouter(DeviceControlManager.setDoNotDisturb(ctx, false, isHindi))
            }
            if (turnOn) {
                if (!DeviceControlManager.hasDndPolicyAccess(ctx)) {
                    return outcomeToRouter(DeviceControlManager.setDoNotDisturb(ctx, true, isHindi))
                }
                return CommandRouter.CommandOutcome.NeedsDeviceConfirmation(
                    actionType = ConfirmedActionType.ENABLE_DND,
                    title = msg("Do Not Disturb चालू करें?", "Enable Do Not Disturb?"),
                    prompt = msg(
                        "Do Not Disturb चालू करने से कॉल और नोटिफिकेशन की आवाज़ बंद हो जाएगी। क्या मैं चालू कर दूँ?",
                        "Enabling Do Not Disturb will silence incoming calls and notifications. Should I turn it on?"
                    )
                )
            }
        }

        // --- 6. Brightness Control ---
        if (has("brightness", "ब्राइटनेस", "चमक", "रोशनी")) {
            if (has("auto", "ऑटो", "setting", "settings", "सेटिंग", "सेटिंग्स")) {
                return openSettingsWithReply(
                    ctx,
                    DeviceControlManager.SettingsTarget.DISPLAY,
                    msg("Auto-brightness और Display सेटिंग्स खोल रही हूँ।", "Opening Display and auto-brightness settings."),
                    msg("Display सेटिंग्स नहीं खुल पाई।", "Couldn't open Display settings.")
                )
            }
            val pct = extractPercentage(t)
            if (pct != null) {
                return outcomeToRouter(DeviceControlManager.setBrightnessPercent(ctx, pct, isHindi))
            }
            if (has("कम", "kam", "low", "down", "decrease", "reduce", "घटा", "dim")) {
                return outcomeToRouter(DeviceControlManager.adjustBrightness(ctx, increase = false, isHindi = isHindi))
            }
            if (has("बढ़ा", "badha", "up", "increase", "high", "raise", "तेज़", "full")) {
                val outcome = if (has("full", "max", "फुल")) {
                    DeviceControlManager.setBrightnessPercent(ctx, 100, isHindi)
                } else {
                    DeviceControlManager.adjustBrightness(ctx, increase = true, isHindi = isHindi)
                }
                return outcomeToRouter(outcome)
            }
        }

        // --- 7. Volume Control (Media, Ringtone, Alarm, Notification, Call) ---
        if (has("volume", "वॉल्यूम", "वोल्यूम", "आवाज़", "आवाज", "aawaz", "sound", "mute", "unmute", "म्यूट", "अनम्यूट")) {
            if (has("sound settings", "sound setting", "साउंड सेटिंग", "साउंड सेटिंग्स")) {
                return openSettingsWithReply(
                    ctx,
                    DeviceControlManager.SettingsTarget.SOUND,
                    msg("Sound सेटिंग्स खोल रही हूँ।", "Opening Sound settings."),
                    msg("Sound सेटिंग्स नहीं खुल पाई।", "Couldn't open Sound settings.")
                )
            }
            val stream = when {
                has("ringtone", "ring", "रिंगटोन", "रिंग") -> DeviceControlManager.VolumeStream.RING
                has("alarm", "अलार्म") -> DeviceControlManager.VolumeStream.ALARM
                has("notification", "नोटिफिकेशन") -> DeviceControlManager.VolumeStream.NOTIFICATION
                has("call", "कॉल") -> DeviceControlManager.VolumeStream.CALL
                else -> DeviceControlManager.VolumeStream.MEDIA
            }
            val pct = extractPercentage(t)
            if (pct != null) {
                return outcomeToRouter(DeviceControlManager.setVolumePercent(ctx, stream, pct, isHindi))
            }
            if (has("unmute", "अनम्यूट")) {
                return outcomeToRouter(
                    DeviceControlManager.adjustVolume(ctx, stream, DeviceControlManager.VolumeDirection.UNMUTE, isHindi)
                )
            }
            if (has("mute", "म्यूट", "आवाज़ बंद", "आवाज बंद", "silent")) {
                return outcomeToRouter(
                    DeviceControlManager.adjustVolume(ctx, stream, DeviceControlManager.VolumeDirection.MUTE, isHindi)
                )
            }
            if (has("बढ़ा", "badha", "up", "increase", "raise", "high", "ज़्यादा", "ज्यादा")) {
                return outcomeToRouter(
                    DeviceControlManager.adjustVolume(ctx, stream, DeviceControlManager.VolumeDirection.RAISE, isHindi)
                )
            }
            if (has("कम", "kam", "down", "decrease", "lower", "low", "reduce", "धीम")) {
                return outcomeToRouter(
                    DeviceControlManager.adjustVolume(ctx, stream, DeviceControlManager.VolumeDirection.LOWER, isHindi)
                )
            }
        }

        // --- 8. Timer Creation ---
        if (has("timer", "टाइमर")) {
            val seconds = parseTimerDurationSeconds(t)
            if (seconds != null) {
                return outcomeToRouter(DeviceControlManager.setTimer(ctx, seconds, "MAX Timer", isHindi))
            }
        }

        // --- 9. Status Queries (Battery, Network, Device Info) ---
        if (has("battery settings", "battery setting", "बैटरी सेटिंग", "बैटरी सेटिंग्स")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.BATTERY,
                msg("बैटरी सेटिंग्स खोल रही हूँ।", "Opening Battery settings."),
                msg("बैटरी सेटिंग्स नहीं खुल पाई।", "Couldn't open Battery settings.")
            )
        }
        if (has("battery", "charging", "चार्जिंग", "चार्ज", "बैटरी")) {
            return CommandRouter.CommandOutcome.Handled(
                DeviceControlManager.formatBatteryReply(ctx, isHindi),
                HaruState.IDLE
            )
        }
        if (has("network status", "internet status", "नेटवर्क स्टेटस", "इंटरनेट स्टेटस", "नेटवर्क कैसा")) {
            return CommandRouter.CommandOutcome.Handled(
                DeviceControlManager.formatNetworkReply(ctx, isHindi),
                HaruState.IDLE
            )
        }
        if (has("device info", "device information", "phone info", "phone information", "डिवाइस जानकारी", "डिवाइस की जानकारी", "फ़ोन की जानकारी", "फोन की जानकारी", "device status")) {
            return CommandRouter.CommandOutcome.Handled(
                DeviceControlManager.formatDeviceInfoReply(ctx, isHindi),
                HaruState.IDLE
            )
        }

        // --- 10. Restricted Toggles & All System Settings ---
        if (has("airplane", "aeroplane", "flight mode", "एयरप्लेन", "फ्लाइट मोड")) {
            return openRestrictedSettings(
                ctx,
                DeviceControlManager.SettingsTarget.AIRPLANE_MODE,
                msg(
                    "Android सुरक्षा नियमों के कारण ऐप्स सीधे Airplane Mode नहीं बदल सकते। मैंने Airplane Mode सेटिंग्स खोल दी हैं।",
                    "Android restricts apps from toggling Airplane Mode directly. I've opened Airplane Mode settings."
                ),
                isHindi
            )
        }
        if (has("location", "gps", "लोकेशन", "जीपीएस") &&
            has("setting", "settings", "सेटिंग", "सेटिंग्स", "on", "off", "चालू", "बंद", "खोलो", "open")
        ) {
            return openRestrictedSettings(
                ctx,
                DeviceControlManager.SettingsTarget.LOCATION,
                msg(
                    "Android लोकेशन स्विच को केवल यूज़र ही बदल सकते हैं। मैंने Location सेटिंग्स खोल दी हैं।",
                    "Location switches require user action in Android. I've opened Location settings."
                ),
                isHindi
            )
        }
        if (has("ringtone", "रिंगटोन") && has("change", "select", "pick", "choose", "setting", "बदल", "चुन", "खोलो", "open")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.RINGTONE,
                msg("रिंगटोन चुनने की स्क्रीन खोल रही हूँ।", "Opening Ringtone settings."),
                msg("रिंगटोन सेटिंग्स नहीं खुल पाई।", "Couldn't open Ringtone settings.")
            )
        }
        if (has("screen timeout", "sleep timeout", "स्क्रीन टाइमआउट", "स्लीप टाइमआउट")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.SCREEN_TIMEOUT,
                msg("Screen Timeout के लिए Display सेटिंग्स खोल रही हूँ।", "Opening Display settings for screen timeout."),
                msg("Display सेटिंग्स नहीं खुल पाई।", "Couldn't open Display settings.")
            )
        }
        if (has("display setting", "display settings", "डिस्प्ले सेटिंग", "डिस्प्ले सेटिंग्स")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.DISPLAY,
                msg("Display सेटिंग्स खोल रही हूँ।", "Opening Display settings."),
                msg("Display सेटिंग्स नहीं खुल पाई।", "Couldn't open Display settings.")
            )
        }
        if (has("app setting", "app settings", "apps setting", "apps settings", "ऐप सेटिंग", "ऐप्स सेटिंग")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.APPS,
                msg("App सेटिंग्स खोल रही हूँ।", "Opening App settings."),
                msg("App सेटिंग्स नहीं खुल पाई।", "Couldn't open App settings.")
            )
        }
        if (has("notification setting", "notification settings", "नोटिफिकेशन सेटिंग", "नोटिफिकेशन सेटिंग्स")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.NOTIFICATIONS,
                msg("Notification सेटिंग्स खोल रही हूँ।", "Opening Notification settings."),
                msg("Notification सेटिंग्स नहीं खुल पाई।", "Couldn't open Notification settings.")
            )
        }
        if (has("storage setting", "storage settings", "स्टोरेज सेटिंग", "स्टोरेज सेटिंग्स")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.STORAGE,
                msg("Storage सेटिंग्स खोल रही हूँ।", "Opening Storage settings."),
                msg("Storage सेटिंग्स नहीं खुल पाई।", "Couldn't open Storage settings.")
            )
        }
        if (has("date and time", "date & time", "date time", "time setting", "डेट और टाइम", "तारीख और समय")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.DATE_TIME,
                msg("Date और Time सेटिंग्स खोल रही हूँ।", "Opening Date and Time settings."),
                msg("Date & Time सेटिंग्स नहीं खुल पाई।", "Couldn't open Date and Time settings.")
            )
        }
        if (has("language setting", "language settings", "भाषा सेटिंग", "लैंग्वेज सेटिंग")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.LANGUAGE,
                msg("Language सेटिंग्स खोल रही हूँ।", "Opening Language settings."),
                msg("Language सेटिंग्स नहीं खुल पाई।", "Couldn't open Language settings.")
            )
        }
        if (has("accessibility setting", "accessibility settings", "एक्सेसिबिलिटी सेटिंग", "एक्सेसिबिलिटी")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.ACCESSIBILITY,
                msg("Accessibility सेटिंग्स खोल रही हूँ।", "Opening Accessibility settings."),
                msg("Accessibility सेटिंग्स नहीं खुल पाई।", "Couldn't open Accessibility settings.")
            )
        }
        if (has("internet setting", "internet settings", "network setting", "network settings", "इंटरनेट सेटिंग", "नेटवर्क सेटिंग")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.INTERNET,
                msg("Internet सेटिंग्स खोल रही हूँ।", "Opening Internet settings."),
                msg("Internet सेटिंग्स नहीं खुल पाई।", "Couldn't open Internet settings.")
            )
        }
        if (has("security setting", "security settings", "सिक्योरिटी सेटिंग", "सुरक्षा सेटिंग")) {
            return openSettingsWithReply(
                ctx,
                DeviceControlManager.SettingsTarget.SECURITY,
                msg("Security सेटिंग्स खोल रही हूँ।", "Opening Security settings."),
                msg("Security सेटिंग्स नहीं खुल पाई।", "Couldn't open Security settings.")
            )
        }

        return null
    }

    internal fun extractPercentage(lower: String): Int? {
        val m = Regex("(\\d{1,3})\\s*(?:%|percent|प्रतिशत|पर्सेंट)").find(lower) ?: return null
        return m.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
    }

    internal fun parseTimerDurationSeconds(lower: String): Int? {
        val hours = Regex("(\\d+)\\s*(?:hours?|hrs?|hr|घंटे|घंटा|घन्टे|ghante)").find(lower)
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val mins = Regex("(\\d+)\\s*(?:minutes?|mins?|min|मिनट)").find(lower)
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val secs = Regex("(\\d+)\\s*(?:seconds?|secs?|sec|सेकंड|सेकेंड)").find(lower)
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val total = (hours * 3600) + (mins * 60) + secs
        return total.takeIf { it > 0 }
    }

    private fun openSettingsWithReply(
        ctx: Context,
        target: DeviceControlManager.SettingsTarget,
        okReply: String,
        failReply: String,
        isHindi: Boolean = okReply.any { it in '\u0900'..'\u097F' }
    ): CommandRouter.CommandOutcome {
        return when (val res = DeviceControlManager.openSettingsTargetDetailed(ctx, target, "${target.name} Settings", isHindi)) {
            PhoneActions.LaunchAttemptResult.Launched -> CommandRouter.CommandOutcome.Handled(okReply, HaruState.HAPPY)
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> CommandRouter.CommandOutcome.BackgroundLaunchBlocked(
                appLabel = res.label,
                packageName = "settings",
                notificationPosted = res.notificationPosted,
                isLockScreen = res.isLockScreen,
                reasonDetail = res.reasonDetail,
                reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                    appLabel = res.label,
                    notificationPosted = res.notificationPosted,
                    isLockScreen = res.isLockScreen,
                    isHindi = isHindi
                )
            )
            PhoneActions.LaunchAttemptResult.Failed -> CommandRouter.CommandOutcome.Handled(failReply, HaruState.SAD)
        }
    }

    private fun openRestrictedSettings(
        ctx: Context,
        target: DeviceControlManager.SettingsTarget,
        guidanceReply: String,
        isHindi: Boolean
    ): CommandRouter.CommandOutcome {
        return when (val res = DeviceControlManager.openSettingsTargetDetailed(ctx, target, "${target.name} Settings", isHindi)) {
            PhoneActions.LaunchAttemptResult.Launched -> CommandRouter.CommandOutcome.Handled(guidanceReply, HaruState.IDLE)
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> CommandRouter.CommandOutcome.BackgroundLaunchBlocked(
                appLabel = res.label,
                packageName = "settings",
                notificationPosted = res.notificationPosted,
                isLockScreen = res.isLockScreen,
                reasonDetail = res.reasonDetail,
                reply = BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                    appLabel = res.label,
                    notificationPosted = res.notificationPosted,
                    isLockScreen = res.isLockScreen,
                    isHindi = isHindi
                )
            )
            PhoneActions.LaunchAttemptResult.Failed -> CommandRouter.CommandOutcome.Handled(
                if (isHindi) "सिस्टम सेटिंग्स नहीं खुल पाई।" else "Couldn't open system settings.",
                HaruState.SAD
            )
        }
    }

    internal fun outcomeToRouter(outcome: DeviceControlManager.ActionOutcome): CommandRouter.CommandOutcome {
        return when (outcome) {
            is DeviceControlManager.ActionOutcome.Succeeded ->
                CommandRouter.CommandOutcome.Handled(outcome.message, outcome.emotion)
            is DeviceControlManager.ActionOutcome.OpenedSettingsPanel ->
                CommandRouter.CommandOutcome.Handled(outcome.message, HaruState.IDLE)
            is DeviceControlManager.ActionOutcome.NeedsPermission ->
                CommandRouter.CommandOutcome.NeedsDevicePermission(outcome.permission, outcome.message)
            is DeviceControlManager.ActionOutcome.FailedOrRestricted ->
                CommandRouter.CommandOutcome.Handled(outcome.message, HaruState.SAD)
        }
    }
}
