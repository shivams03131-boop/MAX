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
        val number: String
    )

    sealed interface CallLookupResult {
        data class Ready(val displayName: String, val number: String) : CallLookupResult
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

    fun openApp(ctx: Context, spoken: String): Boolean =
        openAppDetailed(ctx, spoken) is UniversalAppLauncher.LaunchOutcome.Launched

    fun openAppDetailed(ctx: Context, spoken: String): UniversalAppLauncher.LaunchOutcome =
        UniversalAppLauncher.resolveAndLaunch(ctx, spoken)

    fun openCamera(ctx: Context): Boolean {
        val cameraIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        return (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, cameraIntent) &&
            launch(ctx, cameraIntent)) || openApp(ctx, "camera")
    }

    fun openSettings(ctx: Context): Boolean =
        launch(ctx, Intent(Settings.ACTION_SETTINGS))

    fun openContacts(ctx: Context): Boolean {
        val contactsIntent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
        return (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, contactsIntent) &&
            launch(ctx, contactsIntent)) || openApp(ctx, "contacts")
    }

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

    fun openYouTubeSearch(ctx: Context, query: String): Boolean {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return openApp(ctx, "youtube")
        }
        val pm = ctx.packageManager
        val youtubeSearch = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra(SearchManager.QUERY, cleanQuery)
        }
        if (UniversalAppLauncher.isIntentResolvable(pm, youtubeSearch) && launch(ctx, youtubeSearch)) {
            return true
        }
        val webUri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(cleanQuery))
        val youtubeWeb = Intent(Intent.ACTION_VIEW, webUri).setPackage("com.google.android.youtube")
        if (UniversalAppLauncher.isIntentResolvable(pm, youtubeWeb) && launch(ctx, youtubeWeb)) {
            return true
        }
        val browserFallback = Intent(Intent.ACTION_VIEW, webUri)
        return UniversalAppLauncher.isIntentResolvable(pm, browserFallback) && launch(ctx, browserFallback)
    }

    fun openInstagramSection(ctx: Context, query: String? = null): Boolean {
        val clean = query?.trim().orEmpty()
        if (clean.isBlank()) {
            if (openApp(ctx, "instagram")) return true
            val webFallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/"))
            return UniversalAppLauncher.isIntentResolvable(ctx.packageManager, webFallback) &&
                launch(ctx, webFallback)
        }
        val pm = ctx.packageManager
        val igReelsIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.instagram.com/reels/")
        ).setPackage("com.instagram.android")
        if ((clean.contains("reel", ignoreCase = true) || clean.contains("रील")) &&
            UniversalAppLauncher.isIntentResolvable(pm, igReelsIntent) &&
            launch(ctx, igReelsIntent)
        ) {
            return true
        }
        return openApp(ctx, "instagram")
    }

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
            matches.size == 1 -> CallLookupResult.Ready(matches.first().displayName, matches.first().number)
            else -> CallLookupResult.MultipleMatches(matches.take(5))
        }
    }

    /**
     * Opens the system phone dialer (ACTION_DIAL) with the selected number pre-filled.
     * Never places a call silently and requires no CALL_PHONE permission.
     */
    fun dialNumber(ctx: Context, number: String): Boolean {
        val safeNumber = normalizeDialDigits(number)
        if (safeNumber.isBlank()) return false
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(safeNumber)))
        if (!UniversalAppLauncher.isIntentResolvable(ctx.packageManager, dialIntent)) return false
        return launch(ctx, dialIntent)
    }

    /**
     * Executes an outgoing phone action ONLY after explicit user confirmation.
     * Defaults to ACTION_DIAL; uses ACTION_CALL only when preferDirectCall=true and CALL_PHONE is granted.
     */
    fun executeConfirmedCall(
        ctx: Context,
        number: String,
        preferDirectCall: Boolean = false
    ): Boolean {
        val safeNumber = normalizeDialDigits(number)
        if (safeNumber.isBlank()) return false
        if (preferDirectCall && granted(ctx, Manifest.permission.CALL_PHONE)) {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(safeNumber)))
            if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, callIntent) &&
                launch(ctx, callIntent)
            ) {
                return true
            }
        }
        return dialNumber(ctx, safeNumber)
    }

    internal fun normalizeDialDigits(raw: String): String =
        raw.filterIndexed { index, ch ->
            ch.isDigit() || ch == '#' || ch == '*' || (ch == '+' && index == 0)
        }

    internal fun normalizeNumberForDedup(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    private fun lookupMatchingContacts(ctx: Context, name: String): List<ContactCandidate> {
        val rawMatches = mutableListOf<ContactCandidate>()
        try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$name%"),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val display = cursor.getString(0)?.trim()?.takeIf { it.isNotBlank() } ?: name
                    val number = cursor.getString(1)?.trim()?.takeIf { it.isNotBlank() } ?: continue
                    rawMatches.add(ContactCandidate(display, number))
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }

        // Deduplicate by (lowercase display name + normalized 10-digit number)
        val seen = LinkedHashSet<String>()
        val deduped = mutableListOf<ContactCandidate>()
        for (c in rawMatches) {
            val key = "${c.displayName.lowercase()}|${normalizeNumberForDedup(c.number)}"
            if (seen.add(key)) {
                deduped.add(c)
            }
        }
        val queryLower = name.trim().lowercase()
        val exactMatches = deduped.filter { it.displayName.lowercase() == queryLower }
        // If there is a single exact name match (or multiple numbers under the exact name), prefer exact over partials unless exact itself has duplicates
        return if (exactMatches.size == 1 && deduped.none { it.displayName.lowercase().startsWith("$queryLower ") && exactMatches.isEmpty() }) {
            exactMatches
        } else if (exactMatches.size > 1) {
            exactMatches
        } else {
            deduped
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
