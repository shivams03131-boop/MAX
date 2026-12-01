package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

/**
 * Debug-only App Check provider installer.
 * Lives under src/debug so firebase-appcheck-debug and debug token logic are never compiled into release builds.
 */
internal fun installAppCheckProvider(context: Context, intent: Intent?): Boolean {
    val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
    if (!debugToken.isNullOrEmpty()) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        // Synchronous commit() prevents a race before DebugAppCheckProviderFactory reads the secret.
        prefs.edit()
            .putString(DEBUG_SECRET_KEY, debugToken)
            .commit()
        Log.d(TAG, "App Check debug secret configured from launch intent.")
    }

    val appCheck = FirebaseAppCheck.getInstance()
    appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    Log.i(
        TAG,
        "DebugAppCheckProviderFactory installed. " +
            "Check Logcat tag 'DebugAppCheckProvider' to view the device's Firebase Console debug secret."
    )

    // Pre-fetch once in debug builds so Firebase SDK creates and logs the local debug secret immediately
    // without hardcoding secrets in source control or printing JWT tokens ourselves.
    appCheck.getAppCheckToken(false)
        .addOnSuccessListener {
            Log.d(TAG, "Debug App Check attestation token ready.")
        }
        .addOnFailureListener { ex ->
            Log.w(
                TAG,
                "Debug App Check token pending (register the Logcat DebugAppCheckProvider secret in Firebase Console if enforcement is enabled): ${ex::class.java.simpleName}"
            )
        }
    return true
}
