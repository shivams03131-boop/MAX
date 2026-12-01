package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

@Volatile
private var appCheckConfigured = false

/**
 * Configures Firebase App Check before Compose UI, ViewModels, or any Firebase AI Logic calls.
 * Must be called from MainActivity.onCreate(savedInstanceState) with the launch intent.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val installed = installAppCheckProvider(context.applicationContext, intent)
        appCheckConfigured = installed
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check (${e::class.java.simpleName})", e)
    }
}

/**
 * Ensures App Check has been configured before any Gemini Developer API call, even if a
 * background entry point (such as a sticky service restart) runs without MainActivity.
 */
fun ensureAppCheckConfigured(context: Context): Boolean {
    if (!appCheckConfigured) {
        configureAppCheck(context, null)
    }
    return appCheckConfigured
}

internal fun isAppCheckConfigured(): Boolean = appCheckConfigured

internal fun resetAppCheckConfiguredForTesting() {
    appCheckConfigured = false
}
