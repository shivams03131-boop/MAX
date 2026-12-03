package com.max.assistant

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Composable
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
    return true
}

/** Release builds never have a debug secret. */
internal fun readVariantDebugSecret(context: Context): String? = null

/** Release builds never expose or display debug token setup UI. */
@Composable
internal fun VariantAppCheckDebugButton(tag: String) = Unit
