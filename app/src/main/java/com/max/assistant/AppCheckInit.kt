package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"
private val appCheckLock = Any()

@Volatile
private var appCheckConfigured = false

/**
 * Configures Firebase App Check before Compose UI, ViewModels, or any Firebase AI Logic calls.
 * Must be called from MainActivity.onCreate(savedInstanceState) with the launch intent.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    synchronized(appCheckLock) {
        try {
            val hasIntentDebugToken = BuildConfig.DEBUG &&
                !intent?.getStringExtra("FIREBASE_APPCHECK_DEBUG_TOKEN").isNullOrBlank()
            if (appCheckConfigured && !hasIntentDebugToken) {
                return
            }
            val appCtx = context.applicationContext ?: context
            if (FirebaseApp.getApps(appCtx).isEmpty()) {
                FirebaseApp.initializeApp(appCtx)
            }
            val installed = installAppCheckProvider(appCtx, intent)
            appCheckConfigured = installed
            if (!installed) {
                Log.e(TAG, "App Check provider installation returned false for ${appCtx.packageName}.")
            }
        } catch (e: Exception) {
            appCheckConfigured = false
            val safeReason = GeminiBrain.redactSensitiveInfo(e.message.orEmpty())
            Log.e(
                TAG,
                "Failed to initialize Firebase App Check (${e::class.java.simpleName}: $safeReason)",
                e
            )
        }
    }
}

/**
 * Ensures App Check has been configured before any Gemini Developer API call or background service
 * operation, even if a sticky service restart runs without MainActivity.
 */
fun ensureAppCheckConfigured(context: Context): Boolean {
    if (!appCheckConfigured) {
        configureAppCheck(context, null)
    }
    return appCheckConfigured
}

/**
 * Returns the device-local App Check debug secret in debug builds (null in release builds)
 * after ensuring App Check has been initialized. Never logged.
 */
fun getLocalDebugTokenForSetup(context: Context): String? {
    ensureAppCheckConfigured(context)
    return readVariantDebugSecret(context)
}

internal fun isAppCheckConfigured(): Boolean = appCheckConfigured

internal fun resetAppCheckConfiguredForTesting() {
    synchronized(appCheckLock) {
        appCheckConfigured = false
    }
}
