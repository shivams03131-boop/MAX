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
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        PlayIntegrityAppCheckProviderFactory.getInstance()
    )
    Log.d(TAG, "PlayIntegrityAppCheckProviderFactory installed.")
    return true
}
