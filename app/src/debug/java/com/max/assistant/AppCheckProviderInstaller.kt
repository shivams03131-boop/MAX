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
 * Lives under src/debug so firebase-appcheck-debug and debug token handling are never compiled
 * into release builds, and debug tokens are never hardcoded or exposed in the UI.
 */
internal fun installAppCheckProvider(context: Context, intent: Intent?): Boolean {
    val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim().orEmpty()
    if (intentToken.isNotEmpty()) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        val existingToken = prefs.getString(DEBUG_SECRET_KEY, null)?.trim().orEmpty()
        if (intentToken != existingToken) {
            // Synchronous commit() ensures DebugAppCheckProviderFactory immediately picks up
            // a CI/developer-injected token without ever persisting tokens in source or UI.
            val committed = prefs.edit()
                .putString(DEBUG_SECRET_KEY, intentToken)
                .commit()
            Log.d(TAG, "App Check debug secret applied from launch intent (committed=$committed).")
        }
    }

    val appCheck = FirebaseAppCheck.getInstance()
    appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    Log.i(
        TAG,
        "DebugAppCheckProviderFactory installed for debug build (${context.packageName})."
    )
    return true
}
