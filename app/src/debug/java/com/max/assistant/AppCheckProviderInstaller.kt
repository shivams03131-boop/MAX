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
    val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim().orEmpty()
    val buildConfigToken = BuildConfig.APP_CHECK_DEBUG_TOKEN.trim()
    val resolvedToken = intentToken.ifEmpty { buildConfigToken }

    if (resolvedToken.isNotEmpty()) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        // Synchronous commit() prevents a race before DebugAppCheckProviderFactory reads the secret.
        val committed = prefs.edit()
            .putString(DEBUG_SECRET_KEY, resolvedToken)
            .commit()
        val source = if (intentToken.isNotEmpty()) "launch intent" else "build configuration"
        Log.d(TAG, "App Check debug secret persisted from $source (committed=$committed).")
    } else {
        Log.i(
            TAG,
            "No pre-configured App Check debug token supplied; Firebase SDK will manage a local device UUID " +
                "(check Logcat tag 'DebugAppCheckProvider' and register it in Firebase Console -> App Check)."
        )
    }

    val appCheck = FirebaseAppCheck.getInstance()
    appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    Log.i(
        TAG,
        "DebugAppCheckProviderFactory installed for debug build (${context.packageName})."
    )

    // Pre-fetch once in debug builds so Firebase SDK logs the local UUID if needed and surfaces 403 errors early
    // without logging raw tokens or secrets.
    appCheck.getAppCheckToken(false)
        .addOnSuccessListener { token ->
            Log.d(TAG, "Debug App Check token acquired (expiresAtMs=${token.expireTimeMillis}).")
        }
        .addOnFailureListener { ex ->
            val safeReason = GeminiBrain.redactSensitiveInfo(ex.message.orEmpty())
            Log.e(
                TAG,
                "Debug App Check token exchange failed (${ex::class.java.simpleName}: $safeReason). " +
                    "Verify that the debug UUID logged under tag 'DebugAppCheckProvider' " +
                    "(or GitHub secret APP_CHECK_DEBUG_TOKEN) is registered in Firebase Console -> App Check for ${context.packageName}."
            )
        }
    return true
}
