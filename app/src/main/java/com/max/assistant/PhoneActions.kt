package com.max.assistant

import android.Manifest
import android.annotation.SuppressLint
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
