package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

private const val TAG = "AppCheckInit"

/**
 * Release-only App Check provider installer using Google Play Integrity.
 * Contains no debug provider, fallback, or debug token code.
 */
internal fun installAppCheckProvider(context: Context, intent: Intent?): Boolean {
    val appCheck = FirebaseAppCheck.getInstance()
    appCheck.installAppCheckProviderFactory(
        PlayIntegrityAppCheckProviderFactory.getInstance()
    )
    val installSource = detectAppInstallSource(context)
    Log.i(
        TAG,
        "PlayIntegrityAppCheckProviderFactory installed for release build (${context.packageName}, installSource=$installSource)."
    )
    return true
}
