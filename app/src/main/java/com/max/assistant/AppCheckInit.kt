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
 * Initialized eagerly from MaxApp.onCreate() and also checked in MainActivity.onCreate()/onNewIntent()
 * for optional developer launch intent extras in debug builds.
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

internal fun isAppCheckConfigured(): Boolean = appCheckConfigured

internal fun resetAppCheckConfiguredForTesting() {
    synchronized(appCheckLock) {
        appCheckConfigured = false
    }
}
