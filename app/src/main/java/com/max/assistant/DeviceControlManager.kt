package com.max.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Official Android 8.0 (API 26) – Android 16+ Device Control Manager.
 * Uses only public Android SDK APIs, respects OS version restrictions (Wi-Fi Q+, Bluetooth 13+, Hotspot, Airplane),
 * checks permission grants before acting, and never reports false success.
 */
object DeviceControlManager {

    enum class VolumeStream(val androidStream: Int, val labelHi: String, val labelEn: String) {
        MEDIA(AudioManager.STREAM_MUSIC, "मीडिया वॉल्यूम", "Media volume"),
        RING(AudioManager.STREAM_RING, "रिंगटोन वॉल्यूम", "Ringtone volume"),
        ALARM(AudioManager.STREAM_ALARM, "अलार्म वॉल्यूम", "Alarm volume"),
        NOTIFICATION(AudioManager.STREAM_NOTIFICATION, "नोटिफिकेशन वॉल्यूम", "Notification volume"),
        CALL(AudioManager.STREAM_VOICE_CALL, "कॉल वॉल्यूम", "Call volume")
    }

    enum class VolumeDirection {
        RAISE, LOWER, MUTE, UNMUTE
    }

    enum class PermissionKind {
        WRITE_SETTINGS,
        NOTIFICATION_POLICY,
        BLUETOOTH_CONNECT,
        NOTIFICATION_LISTENER
    }

    enum class SettingsTarget {
        MAIN,
        DISPLAY,
        SOUND,
        BATTERY,
        APPS,
        NOTIFICATIONS,
        STORAGE,
        DATE_TIME,
        LANGUAGE,
        ACCESSIBILITY,
        INTERNET,
        WIFI,
        HOTSPOT,
        BLUETOOTH,
        LOCATION,
        SECURITY,
        AIRPLANE_MODE,
        SCREEN_TIMEOUT,
        RINGTONE
    }

    data class BatterySnapshot(
        val levelPercent: Int,
        val isCharging: Boolean,
        val chargeSourceLabelEn: String,
        val chargeSourceLabelHi: String,
        val temperatureCelsius: Float?
    )

    data class NetworkSnapshot(
        val connected: Boolean,
        val wifiEnabled: Boolean?,
        val transportLabelEn: String,
        val transportLabelHi: String
    )

    data class DeviceInfoSnapshot(
        val manufacturer: String,
        val model: String,
        val androidVersion: String,
        val sdkInt: Int,
        val freeStorageGb: Double,
        val totalStorageGb: Double
    )

    data class DeviceStatusSnapshot(
        val hasFlashlight: Boolean = false,
        val torchEnabled: Boolean = false,
        val wifiEnabled: Boolean? = null,
        val bluetoothSupported: Boolean = true,
        val bluetoothEnabled: Boolean? = null,
        val mediaVolumePercent: Int = 50,
        val ringVolumePercent: Int = 50,
        val isMediaMuted: Boolean = false,
        val brightnessPercent: Int = 50,
        val autoBrightnessEnabled: Boolean = false,
        val dndEnabled: Boolean = false,
        val canWriteSettings: Boolean = false,
        val hasDndAccess: Boolean = false,
        val hasBluetoothConnectPermission: Boolean = true,
        val hasNotificationListenerAccess: Boolean = false,
        val battery: BatterySnapshot = BatterySnapshot(-1, false, "Unknown", "अज्ञात", null),
        val network: NetworkSnapshot = NetworkSnapshot(false, null, "Offline", "ऑफ़लाइन"),
        val deviceInfo: DeviceInfoSnapshot = DeviceInfoSnapshot("Android", "Device", Build.VERSION.RELEASE ?: "", Build.VERSION.SDK_INT, 0.0, 0.0)
    )

    sealed interface ActionOutcome {
        data class Succeeded(val message: String, val emotion: HaruState = HaruState.HAPPY) : ActionOutcome
        data class OpenedSettingsPanel(val message: String, val target: SettingsTarget) : ActionOutcome
        data class NeedsPermission(
            val permission: PermissionKind,
            val message: String
        ) : ActionOutcome
        data class FailedOrRestricted(val message: String) : ActionOutcome
    }

    @Volatile
    private var torchCallbackRegistered = false

    @Volatile
    private var knownTorchState = false

    @Volatile
    private var activeTorchCameraId: String? = null

    @Volatile
    private var onTorchChangedListener: ((Boolean) -> Unit)? = null

    fun setOnTorchChangedListener(listener: ((Boolean) -> Unit)?) {
        onTorchChangedListener = listener
    }

    fun hasFlashlight(ctx: Context): Boolean {
        if (findTorchCameraId(ctx) != null) return true
        return try {
            ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        } catch (_: Exception) {
            false
        }
    }

    fun registerTorchCallback(ctx: Context) {
        if (torchCallbackRegistered) return
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val targetId = findTorchCameraId(ctx)
        if (targetId != null) {
            activeTorchCameraId = targetId
        }
        try {
            cm.registerTorchCallback(
                object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (activeTorchCameraId == null || activeTorchCameraId == cameraId) {
                            knownTorchState = enabled
                            onTorchChangedListener?.invoke(enabled)
                        }
                    }

                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (activeTorchCameraId == cameraId) {
                            knownTorchState = false
                            onTorchChangedListener?.invoke(false)
                        }
                    }
                },
                Handler(Looper.getMainLooper())
            )
            torchCallbackRegistered = true
        } catch (_: Exception) {
        }
    }

    internal fun findTorchCameraId(ctx: Context): String? {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        return try {
            var fallbackFlashId: String? = null
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    return id
                }
                if (fallbackFlashId == null) {
                    fallbackFlashId = id
                }
            }
            fallbackFlashId
        } catch (_: Exception) {
            null
        }
    }

    fun setTorch(ctx: Context, enable: Boolean, isHindi: Boolean): ActionOutcome {
        registerTorchCallback(ctx)
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return ActionOutcome.FailedOrRestricted(
                if (isHindi) "इस डिवाइस में कैमरा फ्लैश सेवा उपलब्ध नहीं है।"
                else "Camera flash service is unavailable on this device."
            )
        val cameraId = findTorchCameraId(ctx)
            ?: return ActionOutcome.FailedOrRestricted(
                if (isHindi) "इस डिवाइस में टॉर्च/फ्लैशलाइट हार्डवेयर नहीं मिला।"
                else "No flashlight hardware was found on this device."
            )
        return try {
            activeTorchCameraId = cameraId
            cm.setTorchMode(cameraId, enable)
            knownTorchState = enable
            onTorchChangedListener?.invoke(enable)
            val msg = if (enable) {
                if (isHindi) "टॉर्च चालू कर दी।" else "Flashlight turned on."
            } else {
                if (isHindi) "टॉर्च बंद कर दी।" else "Flashlight turned off."
            }
            ActionOutcome.Succeeded(msg, if (enable) HaruState.HAPPY else HaruState.IDLE)
        } catch (e: CameraAccessException) {
            val detail = when (e.reason) {
                CameraAccessException.CAMERA_IN_USE,
                CameraAccessException.MAX_CAMERAS_IN_USE ->
                    if (isHindi) "कैमरा अभी किसी दूसरे ऐप में उपयोग हो रहा है, इसलिए टॉर्च नहीं बदल पाई।"
                    else "The camera is currently in use by another app, so the flashlight couldn't be changed."
                CameraAccessException.CAMERA_DISABLED ->
                    if (isHindi) "डिवाइस नीति के कारण कैमरा फ्लैश बंद है।"
                    else "Camera flash is disabled by device policy."
                else ->
                    if (isHindi) "टॉर्च नियंत्रित नहीं हो सकी।"
                    else "Couldn't control the flashlight right now."
            }
            ActionOutcome.FailedOrRestricted(detail)
        } catch (_: SecurityException) {
            ActionOutcome.FailedOrRestricted(
                if (isHindi) "टॉर्च बदलने की अनुमति सिस्टम द्वारा रोकी गई है।"
                else "System security policy blocked flashlight control."
            )
        } catch (_: Exception) {
            ActionOutcome.FailedOrRestricted(
                if (isHindi) "टॉर्च चालू या बंद नहीं हो सकी।"
                else "Flashlight could not be toggled."
            )
        }
    }

    // --- Wi-Fi & Internet ---

    fun isWifiEnabled(ctx: Context): Boolean? {
        return try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return null
            wm.isWifiEnabled
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    fun setWifiEnabled(
        ctx: Context,
        enable: Boolean,
        isHindi: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): ActionOutcome {
        if (sdkInt >= Build.VERSION_CODES.Q) {
            return when (val openRes = openSettingsTargetDetailed(ctx, SettingsTarget.WIFI, "Wi-Fi Settings", isHindi, sdkInt)) {
                PhoneActions.LaunchAttemptResult.Launched -> ActionOutcome.OpenedSettingsPanel(
                    if (isHindi) {
                        "Android 10 और नए वर्ज़न में ऐप सीधे Wi-Fi नहीं बदल सकते। मैंने आपके लिए Wi-Fi कंट्रोल पैनल खोल दिया है।"
                    } else {
                        "Android 10+ restricts apps from toggling Wi-Fi directly. I've opened the Wi-Fi panel for you."
                    },
                    SettingsTarget.WIFI
                )
                is PhoneActions.LaunchAttemptResult.BlockedInBackground -> ActionOutcome.FailedOrRestricted(
                    BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = openRes.label,
                        notificationPosted = openRes.notificationPosted,
                        isLockScreen = openRes.isLockScreen,
                        isHindi = isHindi
                    )
                )
                PhoneActions.LaunchAttemptResult.Failed -> ActionOutcome.FailedOrRestricted(
                    if (isHindi) "Wi-Fi सेटिंग्स नहीं खुल पाई।"
                    else "Couldn't open Wi-Fi settings."
                )
            }
        }

        // Android 8.0–9.0 (API 26–28)
        if (!hasPermission(ctx, Manifest.permission.CHANGE_WIFI_STATE)) {
            val opened = openSettingsTarget(ctx, SettingsTarget.WIFI)
            return if (opened) {
                ActionOutcome.OpenedSettingsPanel(
                    if (isHindi) "Wi-Fi बदलने के लिए Wi-Fi सेटिंग्स खोल रही हूँ।"
                    else "Opening Wi-Fi settings.",
                    SettingsTarget.WIFI
                )
            } else {
                ActionOutcome.FailedOrRestricted(
                    if (isHindi) "Wi-Fi बदलने की अनुमति नहीं मिली।"
                    else "Missing CHANGE_WIFI_STATE permission."
                )
            }
        }

        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val accepted = try {
            wm?.setWifiEnabled(enable) == true
        } catch (_: Exception) {
            false
        }
        return if (accepted) {
            ActionOutcome.Succeeded(
                if (enable) {
                    if (isHindi) "Wi-Fi चालू कर दिया।" else "Wi-Fi turned on."
                } else {
                    if (isHindi) "Wi-Fi बंद कर दिया।" else "Wi-Fi turned off."
                },
                if (enable) HaruState.HAPPY else HaruState.IDLE
            )
        } else {
            val opened = openSettingsTarget(ctx, SettingsTarget.WIFI)
            if (opened) {
                ActionOutcome.OpenedSettingsPanel(
                    if (isHindi) "सिस्टम ने सीधा Wi-Fi बदलाव स्वीकार नहीं किया, इसलिए Wi-Fi सेटिंग्स खोल दी हैं।"
                    else "Android didn't apply the Wi-Fi change directly, so I opened Wi-Fi settings.",
                    SettingsTarget.WIFI
                )
            } else {
                ActionOutcome.FailedOrRestricted(
                    if (isHindi) "Wi-Fi बदला नहीं जा सका।"
                    else "Couldn't change Wi-Fi state."
                )
            }
        }
    }

    // --- Mobile Hotspot ---

    fun handleHotspotCommand(ctx: Context, isHindi: Boolean): ActionOutcome {
        return when (val openRes = openSettingsTargetDetailed(ctx, SettingsTarget.HOTSPOT, "Hotspot Settings", isHindi)) {
            PhoneActions.LaunchAttemptResult.Launched -> ActionOutcome.OpenedSettingsPanel(
                if (isHindi) {
                    "Android सुरक्षा नियमों के कारण ऐप्स सीधे Mobile Hotspot चालू या बंद नहीं कर सकते। मैंने Hotspot और Tethering सेटिंग्स खोल दी हैं।"
                } else {
                    "Android does not allow third-party apps to toggle the Mobile Hotspot directly. I've opened Hotspot & Tethering settings for you."
                },
                SettingsTarget.HOTSPOT
            )
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> ActionOutcome.FailedOrRestricted(
                BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                    appLabel = openRes.label,
                    notificationPosted = openRes.notificationPosted,
                    isLockScreen = openRes.isLockScreen,
                    isHindi = isHindi
                )
            )
            PhoneActions.LaunchAttemptResult.Failed -> ActionOutcome.FailedOrRestricted(
                if (isHindi) "Hotspot सेटिंग्स नहीं खुल पाई।"
                else "Couldn't open Hotspot settings."
            )
        }
    }

    // --- Bluetooth ---

    fun hasBluetoothConnectPermission(ctx: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        if (sdkInt < Build.VERSION_CODES.S) return true
        return hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT)
    }

    fun isBluetoothSupported(ctx: Context): Boolean = getBluetoothAdapter(ctx) != null

    @SuppressLint("MissingPermission")
    fun isBluetoothEnabled(ctx: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean? {
        val adapter = getBluetoothAdapter(ctx) ?: return null
        if (!hasBluetoothConnectPermission(ctx, sdkInt)) return null
        return try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun getBluetoothAdapter(ctx: Context): BluetoothAdapter? {
        return try {
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun setBluetoothEnabled(
        ctx: Context,
        enable: Boolean,
        isHindi: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): ActionOutcome {
        val adapter = getBluetoothAdapter(ctx)
            ?: return ActionOutcome.FailedOrRestricted(
                if (isHindi) "इस डिवाइस में Bluetooth हार्डवेयर उपलब्ध नहीं है।"
                else "Bluetooth hardware is unavailable on this device."
            )

        if (!hasBluetoothConnectPermission(ctx, sdkInt)) {
            return ActionOutcome.NeedsPermission(
                PermissionKind.BLUETOOTH_CONNECT,
                if (isHindi) {
                    "Android 12+ में Bluetooth कंट्रोल के लिए Nearby Devices (Bluetooth) अनुमति ज़रूरी है।"
                } else {
                    "Android 12+ requires Nearby Devices (Bluetooth) permission to manage Bluetooth."
                }
            )
        }

        if (enable) {
            // Android 13+ (API 33+): BluetoothAdapter.enable() is unsupported; use system ACTION_REQUEST_ENABLE flow
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                val requestIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, requestIntent)) {
                    when (val res = launchWithBalPolicy(ctx, "Bluetooth", "bluetooth_enable", requestIntent, isHindi)) {
                        PhoneActions.LaunchAttemptResult.Launched -> return ActionOutcome.OpenedSettingsPanel(
                            if (isHindi) "Bluetooth चालू करने के लिए सिस्टम डायलॉग खोल रही हूँ। कृपया Allow दबाएँ।"
                            else "Opening the system Bluetooth prompt. Please confirm to turn it on.",
                            SettingsTarget.BLUETOOTH
                        )
                        is PhoneActions.LaunchAttemptResult.BlockedInBackground -> return ActionOutcome.FailedOrRestricted(
                            BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                                appLabel = res.label,
                                notificationPosted = res.notificationPosted,
                                isLockScreen = res.isLockScreen,
                                isHindi = isHindi
                            )
                        )
                        PhoneActions.LaunchAttemptResult.Failed -> Unit
                    }
                }
                return when (val res = openSettingsTargetDetailed(ctx, SettingsTarget.BLUETOOTH, "Bluetooth Settings", isHindi, sdkInt)) {
                    PhoneActions.LaunchAttemptResult.Launched -> ActionOutcome.OpenedSettingsPanel(
                        if (isHindi) "Bluetooth सेटिंग्स खोल दी हैं, कृपया वहाँ से चालू करें।"
                        else "Opened Bluetooth settings so you can turn it on.",
                        SettingsTarget.BLUETOOTH
                    )
                    is PhoneActions.LaunchAttemptResult.BlockedInBackground -> ActionOutcome.FailedOrRestricted(
                        BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                            appLabel = res.label,
                            notificationPosted = res.notificationPosted,
                            isLockScreen = res.isLockScreen,
                            isHindi = isHindi
                        )
                    )
                    PhoneActions.LaunchAttemptResult.Failed -> ActionOutcome.FailedOrRestricted(
                        if (isHindi) "Bluetooth प्रॉम्प्ट नहीं खुल सका।"
                        else "Couldn't open the Bluetooth enable prompt."
                    )
                }
            }

            // Android 8–12 (API 26–32)
            val canTryDirect = sdkInt >= Build.VERSION_CODES.S ||
                hasPermission(ctx, Manifest.permission.BLUETOOTH_ADMIN)
            val directOk = if (canTryDirect) {
                try {
                    adapter.enable()
                } catch (_: SecurityException) {
                    false
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
            if (directOk) {
                return ActionOutcome.Succeeded(
                    if (isHindi) "Bluetooth चालू कर दिया।" else "Bluetooth turned on.",
                    HaruState.HAPPY
                )
            }
            val requestIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, requestIntent) &&
                launchActivitySafely(ctx, requestIntent)
            ) {
                return ActionOutcome.OpenedSettingsPanel(
                    if (isHindi) "Bluetooth चालू करने की सिस्टम अनुमति स्क्रीन खोल रही हूँ।"
                    else "Opening the system Bluetooth enable prompt.",
                    SettingsTarget.BLUETOOTH
                )
            }
            return if (openSettingsTarget(ctx, SettingsTarget.BLUETOOTH)) {
                ActionOutcome.OpenedSettingsPanel(
                    if (isHindi) "Bluetooth सेटिंग्स खोल रही हूँ।" else "Opening Bluetooth settings.",
                    SettingsTarget.BLUETOOTH
                )
            } else {
                ActionOutcome.FailedOrRestricted(
                    if (isHindi) "Bluetooth चालू नहीं हो सका।" else "Couldn't turn on Bluetooth."
                )
            }
        } else {
            // Disabling Bluetooth
            if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
                val canTryDirect = sdkInt >= Build.VERSION_CODES.S ||
                    hasPermission(ctx, Manifest.permission.BLUETOOTH_ADMIN)
                val directOk = if (canTryDirect) {
                    try {
                        adapter.disable()
                    } catch (_: SecurityException) {
                        false
                    } catch (_: Exception) {
                        false
                    }
                } else {
                    false
                }
                if (directOk) {
                    return ActionOutcome.Succeeded(
                        if (isHindi) "Bluetooth बंद कर दिया।" else "Bluetooth turned off.",
                        HaruState.IDLE
                    )
                }
            }
            return if (openSettingsTarget(ctx, SettingsTarget.BLUETOOTH)) {
                ActionOutcome.OpenedSettingsPanel(
                    if (isHindi) {
                        "Android 13 और नए वर्ज़न में ऐप्स सीधे Bluetooth बंद नहीं कर सकते। मैंने Bluetooth सेटिंग्स खोल दी हैं।"
                    } else {
                        "Android 13+ restricts apps from disabling Bluetooth directly. I've opened Bluetooth settings."
                    },
                    SettingsTarget.BLUETOOTH
                )
            } else {
                ActionOutcome.FailedOrRestricted(
                    if (isHindi) "Bluetooth सेटिंग्स नहीं खुल पाई।"
                    else "Couldn't open Bluetooth settings."
                )
            }
        }
    }

    // --- Audio / Volume Control ---

    fun getVolumePercent(ctx: Context, stream: VolumeStream): Int {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 50
        return try {
            val min = getStreamMinVolumeCompat(am, stream.androidStream)
            val max = am.getStreamMaxVolume(stream.androidStream).coerceAtLeast(min + 1)
            val cur = am.getStreamVolume(stream.androidStream).coerceIn(min, max)
            (((cur - min).toFloat() / (max - min).toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        } catch (_: Exception) {
            50
        }
    }

    fun adjustVolume(
        ctx: Context,
        stream: VolumeStream,
        direction: VolumeDirection,
        isHindi: Boolean
    ): ActionOutcome {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionOutcome.FailedOrRestricted(
                if (isHindi) "ऑडियो कंट्रोल सेवा उपलब्ध नहीं है।" else "Audio service unavailable."
            )
        val adjustFlag = when (direction) {
            VolumeDirection.RAISE -> AudioManager.ADJUST_RAISE
            VolumeDirection.LOWER -> AudioManager.ADJUST_LOWER
            VolumeDirection.MUTE -> AudioManager.ADJUST_MUTE
            VolumeDirection.UNMUTE -> AudioManager.ADJUST_UNMUTE
        }
        return try {
            val before = am.getStreamVolume(stream.androidStream)
            am.adjustStreamVolume(stream.androidStream, adjustFlag, AudioManager.FLAG_SHOW_UI)
            val after = am.getStreamVolume(stream.androidStream)
            val min = getStreamMinVolumeCompat(am, stream.androidStream)
            val max = am.getStreamMaxVolume(stream.androidStream).coerceAtLeast(min + 1)
            val pct = (((after - min).toFloat() / (max - min).toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            val label = if (isHindi) stream.labelHi else stream.labelEn
            val msg = when (direction) {
                VolumeDirection.RAISE ->
                    if (after == before && after >= max) {
                        if (isHindi) "$label पहले से अधिकतम (100%) पर है।" else "$label is already at maximum (100%)."
                    } else {
                        if (isHindi) "$label बढ़ाकर $pct% कर दिया।" else "$label raised to $pct%."
                    }
                VolumeDirection.LOWER ->
                    if (after == before && after <= min) {
                        if (isHindi) "$label पहले से न्यूनतम (0%) पर है।" else "$label is already at minimum (0%)."
                    } else {
                        if (isHindi) "$label कम करके $pct% कर दिया।" else "$label lowered to $pct%."
                    }
                VolumeDirection.MUTE ->
                    if (isHindi) "$label म्यूट कर दिया।" else "$label muted."
                VolumeDirection.UNMUTE ->
                    if (isHindi) "$label अनम्यूट कर दिया ($pct%)।" else "$label unmuted ($pct%)."
            }
            ActionOutcome.Succeeded(msg, HaruState.HAPPY)
        } catch (_: SecurityException) {
            ActionOutcome.NeedsPermission(
                PermissionKind.NOTIFICATION_POLICY,
                if (isHindi) {
                    "रिंगटोन या सिस्टम वॉल्यूम म्यूट करने के लिए Do Not Disturb अनुमति आवश्यक है।"
                } else {
                    "Modifying ringer/silent mode requires Do Not Disturb access permission."
                }
            )
        } catch (_: Exception) {
            ActionOutcome.FailedOrRestricted(
                if (isHindi) "वॉल्यूम बदला नहीं जा सका।" else "Couldn't change volume."
            )
        }
    }

    fun setVolumePercent(
        ctx: Context,
        stream: VolumeStream,
        percent: Int,
        isHindi: Boolean
    ): ActionOutcome {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionOutcome.FailedOrRestricted(
                if (isHindi) "ऑडियो कंट्रोल सेवा उपलब्ध नहीं है।" else "Audio service unavailable."
            )
        val clampedPct = percent.coerceIn(0, 100)
        return try {
            val min = getStreamMinVolumeCompat(am, stream.androidStream)
            val max = am.getStreamMaxVolume(stream.androidStream).coerceAtLeast(min + 1)
            val targetIndex = (min + ((max - min) * (clampedPct / 100f)).roundToInt()).coerceIn(min, max)
            am.setStreamVolume(stream.androidStream, targetIndex, AudioManager.FLAG_SHOW_UI)
            val actualIndex = am.getStreamVolume(stream.androidStream)
            val actualPct = (((actualIndex - min).toFloat() / (max - min).toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            val label = if (isHindi) stream.labelHi else stream.labelEn
            ActionOutcome.Succeeded(
                if (isHindi) "$label $actualPct% पर सेट कर दिया।" else "$label set to $actualPct%.",
                HaruState.HAPPY
            )
        } catch (_: SecurityException) {
            ActionOutcome.NeedsPermission(
                PermissionKind.NOTIFICATION_POLICY,
                if (isHindi) {
                    "रिंगटोन या नोटिफिकेशन वॉल्यूम बदलने के लिए Do Not Disturb अनुमति आवश्यक है।"
                } else {
                    "Changing ringtone or notification silent levels requires Do Not Disturb access."
                }
            )
        } catch (_: Exception) {
            ActionOutcome.FailedOrRestricted(
                if (isHindi) "वॉल्यूम सेट नहीं हो सका।" else "Couldn't set volume."
            )
        }
    }

    private fun getStreamMinVolumeCompat(am: AudioManager, streamType: Int): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                am.getStreamMinVolume(streamType)
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }
    }

    // --- Brightness Control (requires Settings.System.canWrite / WRITE_SETTINGS) ---

    fun hasWriteSettingsPermission(ctx: Context): Boolean =
        try {
            Settings.System.canWrite(ctx)
        } catch (_: Exception) {
            false
        }

    fun isAutoBrightnessEnabled(ctx: Context): Boolean {
        return try {
            Settings.System.getInt(
                ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        } catch (_: Exception) {
            false
        }
    }

    fun getBrightnessPercent(ctx: Context): Int {
        return try {
            val raw = Settings.System.getInt(
                ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                128
            ).coerceIn(0, 255)
            ((raw / 255f) * 100f).roundToInt().coerceIn(0, 100)
        } catch (_: Exception) {
            50
        }
    }

    fun setBrightnessPercent(ctx: Context, percent: Int, isHindi: Boolean): ActionOutcome {
        if (!hasWriteSettingsPermission(ctx)) {
            return ActionOutcome.NeedsPermission(
                PermissionKind.WRITE_SETTINGS,
                if (isHindi) {
                    "स्क्रीन ब्राइटनेस बदलने के लिए 'Modify system settings' अनुमति आवश्यक है। कृपया अनुमति स्क्रीन से इसे चालू करें।"
                } else {
                    "Changing system screen brightness requires the 'Modify system settings' permission. Please enable it in Android Settings."
                }
            )
        }
        val clampedPct = percent.coerceIn(5, 100)
        val rawValue = ((clampedPct / 100f) * 255f).roundToInt().coerceIn(13, 255)
        return try {
            val cr = ctx.contentResolver
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val ok = Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, rawValue)
            if (ok) {
                val actualPct = getBrightnessPercent(ctx)
                ActionOutcome.Succeeded(
                    if (isHindi) "स्क्रीन ब्राइटनेस $actualPct% कर दी।" else "Screen brightness set to $actualPct%.",
                    HaruState.HAPPY
                )
            } else {
                ActionOutcome.FailedOrRestricted(
                    if (isHindi) "Android ने ब्राइटनेस बदलाव स्वीकार नहीं किया।"
                    else "Android did not apply the brightness change."
                )
            }
        } catch (_: SecurityException) {
            ActionOutcome.NeedsPermission(
                PermissionKind.WRITE_SETTINGS,
                if (isHindi) "कृपया 'Modify system settings' अनुमति दीजिए।"
                else "Please grant 'Modify system settings' permission."
            )
        } catch (_: Exception) {
            ActionOutcome.FailedOrRestricted(
                if (isHindi) "ब्राइटनेस बदली नहीं जा सकी।" else "Couldn't adjust brightness."
            )
        }
    }

    fun adjustBrightness(ctx: Context, increase: Boolean, isHindi: Boolean): ActionOutcome {
        val current = getBrightnessPercent(ctx)
        val next = if (increase) (current + 20).coerceAtMost(100) else (current - 20).coerceAtLeast(10)
        return setBrightnessPercent(ctx, next, isHindi)
    }

    fun openWriteSettingsPermission(ctx: Context): Boolean {
        val packageIntent = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${ctx.packageName}")
        )
        if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, packageIntent) &&
            launchActivitySafely(ctx, packageIntent)
        ) {
            return true
        }
        val genericIntent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
        if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, genericIntent) &&
            launchActivitySafely(ctx, genericIntent)
        ) {
            return true
        }
        return openSettingsTarget(ctx, SettingsTarget.DISPLAY)
    }

    // --- Do Not Disturb ---

    fun hasDndPolicyAccess(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return try {
            nm.isNotificationPolicyAccessGranted
        } catch (_: Exception) {
            false
        }
    }

    fun isDndEnabled(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return try {
            val filter = nm.currentInterruptionFilter
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        } catch (_: Exception) {
            false
        }
    }

    fun setDoNotDisturb(ctx: Context, enable: Boolean, isHindi: Boolean): ActionOutcome {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return ActionOutcome.FailedOrRestricted(
                if (isHindi) "नोटिफिकेशन सेवा उपलब्ध नहीं है।" else "Notification service unavailable."
            )
        if (!hasDndPolicyAccess(ctx)) {
            return ActionOutcome.NeedsPermission(
                PermissionKind.NOTIFICATION_POLICY,
                if (isHindi) {
                    "Do Not Disturb कंट्रोल करने के लिए Notification Policy Access अनुमति ज़रूरी है।"
                } else {
                    "Controlling Do Not Disturb requires Notification Policy Access permission."
                }
            )
        }
        return try {
            val targetFilter = if (enable) {
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            } else {
                NotificationManager.INTERRUPTION_FILTER_ALL
            }
            nm.setInterruptionFilter(targetFilter)
            val msg = if (enable) {
                if (isHindi) "Do Not Disturb चालू कर दिया।" else "Do Not Disturb turned on."
            } else {
                if (isHindi) "Do Not Disturb बंद कर दिया।" else "Do Not Disturb turned off."
            }
            ActionOutcome.Succeeded(msg, if (enable) HaruState.IDLE else HaruState.HAPPY)
        } catch (_: SecurityException) {
            ActionOutcome.NeedsPermission(
                PermissionKind.NOTIFICATION_POLICY,
                if (isHindi) "Do Not Disturb अनुमति आवश्यक है।" else "Do Not Disturb permission required."
            )
        } catch (_: Exception) {
            ActionOutcome.FailedOrRestricted(
                if (isHindi) "Do Not Disturb बदला नहीं जा सका।" else "Couldn't change Do Not Disturb."
            )
        }
    }

    fun openDndPolicyAccessSettings(ctx: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        if (UniversalAppLauncher.isIntentResolvable(ctx.packageManager, intent) &&
            launchActivitySafely(ctx, intent)
        ) {
            return true
        }
        return openSettingsTarget(ctx, SettingsTarget.SOUND)
    }

    // --- Timers ---

    fun setTimer(
        ctx: Context,
        seconds: Int,
        message: String? = "MAX Timer",
        isHindi: Boolean
    ): ActionOutcome {
        val safeSeconds = seconds.coerceIn(1, 24 * 60 * 60)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSeconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (!message.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
            }
        }
        if (!UniversalAppLauncher.isIntentResolvable(ctx.packageManager, intent)) {
            return ActionOutcome.FailedOrRestricted(
                if (isHindi) "टाइमर सेट करने के लिए Clock ऐप नहीं मिला।"
                else "No Clock app was found to set a timer."
            )
        }
        return when (val res = launchWithBalPolicy(ctx, "Timer", "timer", intent, isHindi)) {
            PhoneActions.LaunchAttemptResult.Launched -> {
                val formatted = formatDurationLabel(safeSeconds, isHindi)
                ActionOutcome.Succeeded(
                    if (isHindi) "$formatted का टाइमर खोल रही हूँ।" else "Opening a timer for $formatted.",
                    HaruState.HAPPY
                )
            }
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> ActionOutcome.FailedOrRestricted(
                BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                    appLabel = res.label,
                    notificationPosted = res.notificationPosted,
                    isLockScreen = res.isLockScreen,
                    isHindi = isHindi
                )
            )
            PhoneActions.LaunchAttemptResult.Failed -> ActionOutcome.FailedOrRestricted(
                if (isHindi) "टाइमर सेट करने के लिए Clock ऐप नहीं मिला।"
                else "No Clock app was found to set a timer."
            )
        }
    }

    private fun formatDurationLabel(seconds: Int, isHindi: Boolean): String {
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return buildList {
            if (hrs > 0) add(if (isHindi) "$hrs घंटे" else "$hrs hour${if (hrs > 1) "s" else ""}")
            if (mins > 0) add(if (isHindi) "$mins मिनट" else "$mins minute${if (mins > 1) "s" else ""}")
            if (secs > 0) add(if (isHindi) "$secs सेकंड" else "$secs second${if (secs > 1) "s" else ""}")
        }.joinToString(" ")
    }

    // --- System Settings & Pickers ---

    fun openSettingsTarget(
        ctx: Context,
        target: SettingsTarget,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = openSettingsTargetDetailed(ctx, target, "${target.name} Settings", isHindi = true, sdkInt = sdkInt) is
        PhoneActions.LaunchAttemptResult.Launched

    fun openSettingsTargetDetailed(
        ctx: Context,
        target: SettingsTarget,
        label: String,
        isHindi: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): PhoneActions.LaunchAttemptResult {
        val candidates: List<Intent> = when (target) {
            SettingsTarget.MAIN -> listOf(Intent(Settings.ACTION_SETTINGS))
            SettingsTarget.DISPLAY,
            SettingsTarget.SCREEN_TIMEOUT -> listOf(
                Intent(Settings.ACTION_DISPLAY_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.SOUND -> listOf(
                Intent(Settings.ACTION_SOUND_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.BATTERY -> listOf(
                Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
                Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.APPS -> listOf(
                Intent(Settings.ACTION_APPLICATION_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.NOTIFICATIONS -> buildList {
                add(Intent("android.settings.NOTIFICATION_SETTINGS"))
                if (sdkInt >= Build.VERSION_CODES.O) {
                    add(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(
                            Settings.EXTRA_APP_PACKAGE,
                            ctx.packageName
                        )
                    )
                }
                add(Intent(Settings.ACTION_SOUND_SETTINGS))
                add(Intent(Settings.ACTION_SETTINGS))
            }
            SettingsTarget.STORAGE -> listOf(
                Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
                Intent(Settings.ACTION_MEMORY_CARD_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.DATE_TIME -> listOf(
                Intent(Settings.ACTION_DATE_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.LANGUAGE -> listOf(
                Intent(Settings.ACTION_LOCALE_SETTINGS),
                Intent(Settings.ACTION_INPUT_METHOD_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.ACCESSIBILITY -> listOf(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.INTERNET -> buildList {
                if (sdkInt >= Build.VERSION_CODES.Q) {
                    add(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                }
                add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                add(Intent(Settings.ACTION_WIFI_SETTINGS))
                add(Intent(Settings.ACTION_SETTINGS))
            }
            SettingsTarget.WIFI -> buildList {
                if (sdkInt >= Build.VERSION_CODES.Q) {
                    add(Intent(Settings.Panel.ACTION_WIFI))
                    add(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                }
                add(Intent(Settings.ACTION_WIFI_SETTINGS))
                add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                add(Intent(Settings.ACTION_SETTINGS))
            }
            SettingsTarget.HOTSPOT -> listOf(
                Intent("android.settings.TETHER_SETTINGS"),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
                Intent(Settings.ACTION_WIFI_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.BLUETOOTH -> listOf(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.LOCATION -> listOf(
                Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.SECURITY -> listOf(
                Intent(Settings.ACTION_SECURITY_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.AIRPLANE_MODE -> listOf(
                Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            SettingsTarget.RINGTONE -> listOf(
                Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                },
                Intent(Settings.ACTION_SOUND_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
        }

        val pm = ctx.packageManager
        val resolvedIntent = candidates.firstOrNull { UniversalAppLauncher.isIntentResolvable(pm, it) }
            ?: candidates.firstOrNull()
            ?: return PhoneActions.LaunchAttemptResult.Failed
        return launchWithBalPolicy(ctx, label, "settings_${target.name.lowercase()}", resolvedIntent, isHindi)
    }

    // --- Battery, Network & Device Info ---

    fun readBatteryInfo(ctx: Context): BatterySnapshot {
        return try {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
            val level = if (rawLevel >= 0) ((rawLevel * 100f) / scale).roundToInt().coerceIn(0, 100) else {
                val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1
            }
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            val (srcEn, srcHi) = when {
                plugged == BatteryManager.BATTERY_PLUGGED_AC -> "AC Charger" to "चार्जर (AC)"
                plugged == BatteryManager.BATTERY_PLUGGED_USB -> "USB" to "USB"
                plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless" to "वायरलेस"
                isCharging -> "Charging" to "चार्ज हो रही है"
                else -> "On battery" to "बैटरी पर"
            }
            val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?: Int.MIN_VALUE
            val tempC = if (tempTenths != Int.MIN_VALUE && tempTenths > -500 && tempTenths < 1200) {
                tempTenths / 10f
            } else {
                null
            }
            BatterySnapshot(level, isCharging, srcEn, srcHi, tempC)
        } catch (_: Exception) {
            BatterySnapshot(-1, false, "Unknown", "अज्ञात", null)
        }
    }

    fun readNetworkStatus(ctx: Context): NetworkSnapshot {
        val wifiEnabled = isWifiEnabled(ctx)
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            if (caps == null) {
                return NetworkSnapshot(
                    connected = false,
                    wifiEnabled = wifiEnabled,
                    transportLabelEn = "Offline",
                    transportLabelHi = "ऑफ़लाइन (कोई नेटवर्क नहीं)"
                )
            }
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val (en, hi) = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected" to "Wi-Fi से जुड़ा है"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data Connected" to "मोबाइल डेटा सक्रिय है"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet Connected" to "ईथरनेट से जुड़ा है"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN Connected" to "VPN सक्रिय है"
                hasInternet -> "Connected" to "इंटरनेट सक्रिय है"
                else -> "Offline" to "ऑफ़लाइन"
            }
            NetworkSnapshot(
                connected = hasInternet,
                wifiEnabled = wifiEnabled,
                transportLabelEn = en,
                transportLabelHi = hi
            )
        } catch (_: Exception) {
            NetworkSnapshot(false, wifiEnabled, "Unknown", "अज्ञात")
        }
    }

    fun readDeviceInfo(ctx: Context): DeviceInfoSnapshot {
        val manufacturer = (Build.MANUFACTURER ?: "Android")
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString() }
        val model = Build.MODEL ?: "Phone"
        val release = Build.VERSION.RELEASE ?: ""
        val (freeGb, totalGb) = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val free = stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            val total = stat.totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            free to total
        } catch (_: Exception) {
            0.0 to 0.0
        }
        return DeviceInfoSnapshot(
            manufacturer = manufacturer,
            model = model,
            androidVersion = release,
            sdkInt = Build.VERSION.SDK_INT,
            freeStorageGb = freeGb,
            totalStorageGb = totalGb
        )
    }

    fun formatBatteryReply(ctx: Context, isHindi: Boolean): String {
        val b = readBatteryInfo(ctx)
        if (b.levelPercent < 0) {
            return if (isHindi) "अभी बैटरी की जानकारी उपलब्ध नहीं है।"
            else "Battery information is unavailable right now."
        }
        val stateWord = if (b.isCharging) {
            if (isHindi) "चार्ज हो रही है (${b.chargeSourceLabelHi})" else "charging (${b.chargeSourceLabelEn})"
        } else {
            if (isHindi) "चार्ज नहीं हो रही है" else "not charging"
        }
        val tempPart = b.temperatureCelsius?.let {
            if (isHindi) String.format(Locale.ENGLISH, ", तापमान %.1f°C", it)
            else String.format(Locale.ENGLISH, ", temperature %.1f°C", it)
        }.orEmpty()
        return if (isHindi) {
            "बैटरी ${b.levelPercent}% है और अभी $stateWord$tempPart।"
        } else {
            "Battery is at ${b.levelPercent}%, $stateWord$tempPart."
        }
    }

    fun formatNetworkReply(ctx: Context, isHindi: Boolean): String {
        val net = readNetworkStatus(ctx)
        val bt = isBluetoothEnabled(ctx)
        val wifiPart = when (net.wifiEnabled) {
            true -> if (isHindi) "Wi-Fi चालू है" else "Wi-Fi is on"
            false -> if (isHindi) "Wi-Fi बंद है" else "Wi-Fi is off"
            null -> ""
        }
        val btPart = when (bt) {
            true -> if (isHindi) "Bluetooth चालू है" else "Bluetooth is on"
            false -> if (isHindi) "Bluetooth बंद है" else "Bluetooth is off"
            null -> ""
        }
        val extras = listOf(wifiPart, btPart).filter { it.isNotBlank() }.joinToString(", ")
        return if (isHindi) {
            listOf(net.transportLabelHi, extras).filter { it.isNotBlank() }.joinToString("। ") + "।"
        } else {
            listOf(net.transportLabelEn, extras).filter { it.isNotBlank() }.joinToString(". ") + "."
        }
    }

    fun formatDeviceInfoReply(ctx: Context, isHindi: Boolean): String {
        val info = readDeviceInfo(ctx)
        val battery = readBatteryInfo(ctx)
        val storageText = if (info.totalStorageGb > 0.1) {
            if (isHindi) {
                String.format(Locale.ENGLISH, "। खाली स्टोरेज %.1f GB / %.1f GB", info.freeStorageGb, info.totalStorageGb)
            } else {
                String.format(Locale.ENGLISH, ", %.1f GB free of %.1f GB storage", info.freeStorageGb, info.totalStorageGb)
            }
        } else ""
        val batteryText = if (battery.levelPercent >= 0) {
            if (isHindi) "। बैटरी ${battery.levelPercent}%" else ", battery ${battery.levelPercent}%"
        } else ""
        return if (isHindi) {
            "यह ${info.manufacturer} ${info.model} है, Android ${info.androidVersion} (API ${info.sdkInt})$batteryText$storageText।"
        } else {
            "This is a ${info.manufacturer} ${info.model} running Android ${info.androidVersion} (API ${info.sdkInt})$batteryText$storageText."
        }
    }

    fun getStatusSnapshot(ctx: Context): DeviceStatusSnapshot {
        val mediaVol = getVolumePercent(ctx, VolumeStream.MEDIA)
        return DeviceStatusSnapshot(
            hasFlashlight = hasFlashlight(ctx),
            torchEnabled = knownTorchState,
            wifiEnabled = isWifiEnabled(ctx),
            bluetoothSupported = isBluetoothSupported(ctx),
            bluetoothEnabled = isBluetoothEnabled(ctx),
            mediaVolumePercent = mediaVol,
            ringVolumePercent = getVolumePercent(ctx, VolumeStream.RING),
            isMediaMuted = mediaVol == 0,
            brightnessPercent = getBrightnessPercent(ctx),
            autoBrightnessEnabled = isAutoBrightnessEnabled(ctx),
            dndEnabled = isDndEnabled(ctx),
            canWriteSettings = hasWriteSettingsPermission(ctx),
            hasDndAccess = hasDndPolicyAccess(ctx),
            hasBluetoothConnectPermission = hasBluetoothConnectPermission(ctx),
            hasNotificationListenerAccess = MaxNotificationListenerService.isNotificationAccessEnabled(ctx),
            battery = readBatteryInfo(ctx),
            network = readNetworkStatus(ctx),
            deviceInfo = readDeviceInfo(ctx)
        )
    }

    private fun hasPermission(ctx: Context, permission: String): Boolean =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun launchWithBalPolicy(
        ctx: Context,
        label: String,
        packageHint: String,
        intent: Intent,
        isHindi: Boolean
    ): PhoneActions.LaunchAttemptResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = label,
                    packageName = packageHint,
                    launchIntent = intent,
                    isHindi = isHindi,
                    isLockScreen = true
                )
                PhoneActions.LaunchAttemptResult.BlockedInBackground(
                    label = label,
                    notificationPosted = fallback.posted,
                    isLockScreen = true,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = label,
                    packageName = packageHint,
                    launchIntent = intent,
                    isHindi = isHindi,
                    isLockScreen = false
                )
                PhoneActions.LaunchAttemptResult.BlockedInBackground(
                    label = label,
                    notificationPosted = fallback.posted,
                    isLockScreen = false,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                try {
                    ctx.startActivity(intent)
                    PhoneActions.LaunchAttemptResult.Launched
                } catch (_: Exception) {
                    PhoneActions.LaunchAttemptResult.Failed
                }
            }
        }
    }

    private fun launchActivitySafely(ctx: Context, intent: Intent): Boolean =
        launchWithBalPolicy(ctx, "System Settings", "settings", intent, isHindi = true) is
            PhoneActions.LaunchAttemptResult.Launched
}
