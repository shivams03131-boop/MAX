package com.max.assistant

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

/**
 * Native Android App Lock using BiometricPrompt (API 28+) / BiometricManager (API 29+)
 * and KeyguardManager device credential fallback (API 26-27 or non-biometric PIN/pattern).
 */
object BiometricLockHelper {

    data class DeviceLockAvailability(
        val hasStrongBiometricOrCredential: Boolean,
        val statusSummary: String
    )

    fun inspectAvailability(ctx: Context): DeviceLockAvailability {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isDeviceSecure = km?.isDeviceSecure == true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = ctx.getSystemService(BiometricManager::class.java)
            val res = bm?.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            return when (res) {
                BiometricManager.BIOMETRIC_SUCCESS ->
                    DeviceLockAvailability(true, "Biometric & Device Lock Ready")
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                    DeviceLockAvailability(
                        isDeviceSecure,
                        if (isDeviceSecure) "PIN / Pattern Device Lock Ready"
                        else "No fingerprint, face, or screen PIN configured on this device"
                    )
                else ->
                    DeviceLockAvailability(
                        isDeviceSecure,
                        if (isDeviceSecure) "Device Lock Fallback Ready"
                        else "Biometric hardware unavailable & screen lock disabled"
                    )
            }
        }
        return DeviceLockAvailability(
            hasStrongBiometricOrCredential = isDeviceSecure,
            statusSummary = if (isDeviceSecure) "Device PIN / Pattern Lock Ready"
            else "Set a screen PIN/Pattern in Android Settings to enable App Lock"
        )
    }

    @Suppress("DEPRECATION")
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit,
        onLaunchCredentialIntent: (Intent) -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val prompt = BiometricPrompt.Builder(activity)
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                    .build()
                prompt.authenticate(
                    CancellationSignal(),
                    ContextCompat.getMainExecutor(activity),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            onSuccess()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            onFailure(errString?.toString() ?: "Authentication cancelled")
                        }

                        override fun onAuthenticationFailed() {
                            onFailure("Authentication not recognized. Try again.")
                        }
                    }
                )
                return
            } catch (_: Exception) {
                // Fall back to KeyguardManager credential intent below
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val credIntent = km?.createConfirmDeviceCredentialIntent(title, subtitle)
            if (credIntent != null) {
                onLaunchCredentialIntent(credIntent)
                return
            }
        }

        val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val intent = km?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (intent != null) {
            onLaunchCredentialIntent(intent)
        } else {
            onFailure("No biometric or screen lock credential enrolled on this device.")
        }
    }
}
