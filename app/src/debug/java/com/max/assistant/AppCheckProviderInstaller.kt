package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import java.util.UUID

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

/**
 * Debug-only App Check provider installer.
 * Lives under src/debug so firebase-appcheck-debug and debug token logic are never compiled into release builds.
 * Normal Play Store release builds never use this implementation.
 */
internal fun installAppCheckProvider(context: Context, intent: Intent?): Boolean {
    val persistenceKey = FirebaseApp.getInstance().persistenceKey
    val prefs = context.getSharedPreferences(
        "$DEBUG_STORE_PREFIX$persistenceKey",
        Context.MODE_PRIVATE
    )

    val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim().orEmpty()
    val buildConfigToken = BuildConfig.APP_CHECK_DEBUG_TOKEN.trim()
    val existingToken = prefs.getString(DEBUG_SECRET_KEY, null)?.trim().orEmpty()
    val resolvedToken = intentToken.ifEmpty {
        buildConfigToken.ifEmpty {
            existingToken.ifEmpty { UUID.randomUUID().toString() }
        }
    }

    if (resolvedToken != existingToken) {
        // Synchronous commit() ensures DebugAppCheckProviderFactory immediately reads this secret
        // and makes it synchronously available via readVariantDebugSecret() on the device.
        val committed = prefs.edit()
            .putString(DEBUG_SECRET_KEY, resolvedToken)
            .commit()
        val source = when {
            intentToken.isNotEmpty() -> "launch intent"
            buildConfigToken.isNotEmpty() -> "build configuration"
            else -> "local debug generator"
        }
        Log.d(TAG, "App Check debug secret ready from $source (committed=$committed).")
    }

    val appCheck = FirebaseAppCheck.getInstance()
    appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    Log.i(
        TAG,
        "DebugAppCheckProviderFactory installed for debug build (${context.packageName})."
    )
    return true
}

/**
 * Reads the device-local App Check debug secret generated in debug builds
 * so a developer testing directly on a phone without ADB can copy it into Firebase Console.
 * Never logs the secret and is compiled out of release builds.
 */
internal fun readVariantDebugSecret(context: Context): String? {
    val appCtx = context.applicationContext ?: context
    if (FirebaseApp.getApps(appCtx).isEmpty()) return null
    val persistenceKey = FirebaseApp.getInstance().persistenceKey
    val prefs = appCtx.getSharedPreferences(
        "$DEBUG_STORE_PREFIX$persistenceKey",
        Context.MODE_PRIVATE
    )
    return prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }
}
