package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

private const val TAG = "AppCheckInit"

/**
 * Release-only App Check provider installer using Google Play Integrity.
 * Contains no debug provider or debug token code.
 */
internal fun installAppCheckProvider(context: Context, intent: Intent?): Boolean {
    val appCheck = FirebaseAppCheck.getInstance()
    appCheck.installAppCheckProviderFactory(
        PlayIntegrityAppCheckProviderFactory.getInstance()
    )
    Log.i(TAG, "PlayIntegrityAppCheckProviderFactory installed for release build (${context.packageName}).")

    appCheck.getAppCheckToken(false)
        .addOnSuccessListener { token ->
            Log.d(TAG, "Play Integrity App Check token acquired (expiresAtMs=${token.expireTimeMillis}).")
        }
        .addOnFailureListener { ex ->
            val safeReason = GeminiBrain.redactSensitiveInfo(ex.message.orEmpty())
            Log.e(
                TAG,
                "Play Integrity App Check token exchange failed (${ex::class.java.simpleName}: $safeReason). " +
                    "Verify release SHA-256 certificate and Play Integrity linking in Firebase Console / Google Play Console."
            )
        }
    return true
}

/** Release builds never have a debug secret. */
internal fun readVariantDebugSecret(context: Context): String? = null
