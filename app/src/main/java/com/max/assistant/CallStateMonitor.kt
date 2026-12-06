package com.max.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitors telephony call state transitions (RINGING -> OFFHOOK -> IDLE) when READ_PHONE_STATE
 * is granted strictly to clear active call sessions when a call ends and restore background voice
 * recognition cleanly. Never relies on READ_PHONE_STATE alone to determine caller phone numbers.
 */
object CallStateMonitor {

    private const val TAG = "CallStateMonitor"

    private val registered = AtomicBoolean(false)
    private var registeredContext: Context? = null
    private var api31Callback: Any? = null

    @Suppress("DEPRECATION")
    private var legacyListener: PhoneStateListener? = null

    fun hasReadPhoneStatePermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun ensureRegistered(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (!hasReadPhoneStatePermission(appCtx)) return
        if (registered.get() && registeredContext === appCtx) return
        unregister()

        val tm = appCtx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        handleCallStateChanged(state)
                    }
                }
                tm.registerTelephonyCallback(appCtx.mainExecutor, callback)
                api31Callback = callback
                registeredContext = appCtx
                registered.set(true)
            } else {
                registerLegacyListener(tm, appCtx)
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "READ_PHONE_STATE unavailable when registering listener: ${se.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register call state monitor: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyListener(tm: TelephonyManager, appCtx: Context) {
        val listener = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                // Intentionally ignore legacy phoneNumber parameter; caller ID comes from CallScreeningService.
                handleCallStateChanged(state)
            }
        }
        tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
        legacyListener = listener
        registeredContext = appCtx
        registered.set(true)
    }

    @Synchronized
    fun unregister() {
        val appCtx = registeredContext
        val tm = appCtx?.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = api31Callback as? TelephonyCallback
                if (cb != null) {
                    tm?.unregisterTelephonyCallback(cb)
                }
            } else {
                @Suppress("DEPRECATION")
                val listener = legacyListener
                if (listener != null) {
                    @Suppress("DEPRECATION")
                    tm?.listen(listener, PhoneStateListener.LISTEN_NONE)
                }
            }
        } catch (_: Exception) {
        }
        api31Callback = null
        legacyListener = null
        registeredContext = null
        registered.set(false)
    }

    fun handleCallStateChanged(state: Int) {
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                Log.d(TAG, "Call state RINGING observed.")
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                MaxController.onCallAnsweredOrOffhook()
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                CallSessionManager.clearCurrentCall()
                MaxController.onCallEnded()
            }
        }
    }

    internal fun resetForTesting() {
        unregister()
    }
}
