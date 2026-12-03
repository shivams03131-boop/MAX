package com.max.assistant

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

/**
 * Developer-only helper UI for copying a local Debug Token in Debug builds.
 * Replaced by a no-op stub in src/release.
 */
@Composable
internal fun VariantAppCheckDebugButton(tag: String) {
    val ctx = LocalContext.current
    OutlinedButton(
        onClick = { copyAppCheckDebugTokenToClipboard(ctx) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
    ) {
        Icon(
            imageVector = Icons.Outlined.ContentCopy,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.btn_copy_debug_token), maxLines = 1)
    }
}

private fun copyAppCheckDebugTokenToClipboard(ctx: Context) {
    val token = getLocalDebugTokenForSetup(ctx)
    if (!token.isNullOrBlank()) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("Firebase App Check Debug Token", token).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
        }
        cm?.setPrimaryClip(clip)
        Toast.makeText(
            ctx,
            ctx.getString(R.string.msg_debug_token_copied),
            Toast.LENGTH_LONG
        ).show()
    } else {
        Toast.makeText(
            ctx,
            ctx.getString(R.string.msg_debug_token_unavailable),
            Toast.LENGTH_SHORT
        ).show()
    }
}
