package com.max.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent

/**
 * Official Android phone control APIs (respecting Android 15+ permissions and user confirmation).
 */
object PhoneActions {

    sealed interface CallLookupResult {
        data class Ready(val displayName: String, val number: String) : CallLookupResult
        data object NoPermission : CallLookupResult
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

    private val aliases = mapOf(
        "यूट्यूब" to "youtube", "यूटयूब" to "youtube",
        "you tube" to "youtube", "u tube" to "youtube",
        "youtube music" to "youtube music", "yt music" to "youtube music", "वाइटी म्यूजिक" to "youtube music",
        "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp",
        "वॉट्सऐप" to "whatsapp", "व्हाट्स ऐप" to "whatsapp",
        "whats app" to "whatsapp", "what's app" to "whatsapp",
        "इंस्टाग्राम" to "instagram", "फेसबुक" to "facebook", "क्रोम" to "chrome",
        "कैमरा" to "camera", "गैलरी" to "gallery",
        "सेटिंग" to "settings", "सेटिंग्स" to "settings",
        "कॉन्टैक्ट" to "contacts", "कॉन्टैक्ट्स" to "contacts",
        "मैप्स" to "maps", "गूगल मैप्स" to "maps", "google maps" to "maps",
        "गूगल" to "google",
        "टेलीग्राम" to "telegram", "स्नैपचैट" to "snapchat",
        "फोन" to "phone", "फ़ोन" to "phone", "कैलकुलेटर" to "calculator",
        "घड़ी" to "clock", "अलार्म" to "clock",
        "जीमेल" to "gmail", "स्पॉटिफाई" to "spotify", "नेटफ्लिक्स" to "netflix",
        "प्ले स्टोर" to "play store", "playstore" to "play store"
    )

    private val knownPackages = mapOf(
        "youtube" to listOf("com.google.android.youtube"),
        "youtube music" to listOf("com.google.android.apps.youtube.music"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "chrome" to listOf("com.android.chrome"),
        "instagram" to listOf("com.instagram.android"),
        "facebook" to listOf("com.facebook.katana"),
        "spotify" to listOf("com.spotify.music"),
        "telegram" to listOf("org.telegram.messenger"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "play store" to listOf("com.android.vending"),
        "snapchat" to listOf("com.snapchat.android"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "calculator" to listOf("com.google.android.calculator", "com.android.calculator2"),
        "clock" to listOf("com.google.android.deskclock", "com.android.deskclock")
    )

    private fun granted(ctx: Context, p: String) =
        ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Android blocks background activity starts; an enabled Accessibility service is allowed to start them. */
    private fun launch(ctx: Context, i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val acc = MaxAccessibilityService.instance
        if (acc != null) {
            try {
                acc.startActivity(i)
                return true
            } catch (_: Exception) {
            }
        }
        return try {
            ctx.startActivity(i)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openApp(ctx: Context, spoken: String): Boolean {
        val cleaned = spoken.trim().lowercase()
            .removeSuffix(" ऐप")
            .removeSuffix(" app")
            .trim()
        if (cleaned.isBlank()) return false

        val target = aliases[cleaned] ?: cleaned
        val compactTarget = target.replace(Regex("[\\s._-]+"), "")
        val pm = ctx.packageManager

        knownPackages[target]?.forEach { pkg ->
            val knownIntent = pm.getLaunchIntentForPackage(pkg)
            if (knownIntent != null && launch(ctx, knownIntent)) {
                return true
            }
        }

        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            0
        )
        val match = apps.firstOrNull {
            val label = it.loadLabel(pm).toString().trim()
            label.equals(target, ignoreCase = true) || label.equals(cleaned, ignoreCase = true)
        } ?: apps.firstOrNull {
            val compactLabel = it.loadLabel(pm).toString().lowercase().replace(Regex("[\\s._-]+"), "")
            compactLabel == compactTarget
        } ?: apps.firstOrNull {
            val label = it.loadLabel(pm).toString().lowercase()
            label.contains(target) || label.contains(cleaned) ||
                label.replace(Regex("[\\s._-]+"), "").contains(compactTarget)
        } ?: return false

        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(match.activityInfo.packageName, match.activityInfo.name)
        return launch(ctx, intent)
    }

    fun openCamera(ctx: Context): Boolean {
        val cameraIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        return launch(ctx, cameraIntent) || openApp(ctx, "camera")
    }

    fun openSettings(ctx: Context): Boolean =
        launch(ctx, Intent(Settings.ACTION_SETTINGS))

    fun openContacts(ctx: Context): Boolean =
        launch(ctx, Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)) ||
            openApp(ctx, "contacts")

    fun setAlarm(ctx: Context, hour24: Int, minute: Int, message: String? = null): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (!message.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
        }
        return launch(ctx, intent)
    }

    /**
     * Resolves a phone number or contact name for confirmation BEFORE placing any outgoing call.
     */
    fun prepareCall(ctx: Context, nameOrNumber: String): CallLookupResult {
        if (!granted(ctx, Manifest.permission.CALL_PHONE)) {
            return CallLookupResult.NoPermission
        }
        val query = nameOrNumber.trim()
        if (query.isEmpty()) return CallLookupResult.NotFound

        val digits = query.filter { it.isDigit() || it == '+' }
        return if (digits.length >= 6) {
            CallLookupResult.Ready(displayName = query, number = digits)
        } else {
            if (!granted(ctx, Manifest.permission.READ_CONTACTS)) {
                return CallLookupResult.NoPermission
            }
            val found = lookupContact(ctx, query) ?: return CallLookupResult.NotFound
            CallLookupResult.Ready(displayName = found.first, number = found.second)
        }
    }

    /**
     * Executes an outgoing phone call ONLY after explicit user confirmation.
     */
    fun executeConfirmedCall(ctx: Context, number: String): Boolean {
        if (!granted(ctx, Manifest.permission.CALL_PHONE)) return false
        val safeNumber = number.filter { it.isDigit() || it == '+' || it == '#' || it == '*' }
        if (safeNumber.isBlank()) return false
        return launch(ctx, Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(safeNumber))))
    }

    private fun lookupContact(ctx: Context, name: String): Pair<String, String>? {
        return try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$name%"),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val display = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: name
                    val number = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: return null
                    display to number
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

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
