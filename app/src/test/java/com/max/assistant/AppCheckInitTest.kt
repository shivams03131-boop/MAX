package com.max.assistant

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppCheckInitTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetAppCheckConfiguredForTesting()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:000000000000:android:0000000000000000")
                    .setApiKey("test-placeholder-key")
                    .setProjectId("test-project-id")
                    .build()
            )
        }
        clearDebugTokenPrefs()
    }

    @After
    fun tearDown() {
        clearDebugTokenPrefs()
        resetAppCheckConfiguredForTesting()
    }

    private fun clearDebugTokenPrefs() {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        ).edit().clear().commit()
    }

    @Test
    fun `configureAppCheck installs variant provider and applies intent secret only in debug builds`() {
        val syntheticSecret = "unit-test-debug-token-0000"
        val launchIntent = Intent().putExtra("FIREBASE_APPCHECK_DEBUG_TOKEN", syntheticSecret)

        assertFalse(isAppCheckConfigured())
        configureAppCheck(context, launchIntent)
        assertTrue(isAppCheckConfigured())

        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        if (BuildConfig.DEBUG) {
            assertEquals(
                syntheticSecret,
                prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
            )
        } else {
            assertNull(prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null))
        }
    }

    @Test
    fun `ensureAppCheckConfigured configures App Check idempotently when not yet initialized`() {
        assertFalse(isAppCheckConfigured())
        assertTrue(ensureAppCheckConfigured(context))
        assertTrue(isAppCheckConfigured())
        assertTrue(ensureAppCheckConfigured(context))
    }

    @Test
    fun `MaxApp initializes App Check early before Firebase SDK usage`() {
        assertTrue(MaxApp.appCheckInitializedAtAppStart)
    }

    @Test
    fun `BuildConfig does not embed any APP_CHECK_DEBUG_TOKEN field`() {
        val field = runCatching {
            BuildConfig::class.java.getDeclaredField("APP_CHECK_DEBUG_TOKEN")
        }.getOrNull()
        assertNull(field)
    }

    @Test
    fun `detectAppInstallSource distinguishes Google Play sideload and unknown installers`() {
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val pkg = context.packageName

        shadowPm.setInstallSourceInfo(pkg, null, null)
        assertEquals(AppInstallSource.UNKNOWN, detectAppInstallSource(context))

        shadowPm.setInstallSourceInfo(pkg, null, "com.google.android.packageinstaller")
        assertEquals(AppInstallSource.SIDELOADED_OR_OTHER, detectAppInstallSource(context))

        shadowPm.setInstallSourceInfo(pkg, "com.android.vending", "com.android.vending")
        assertEquals(AppInstallSource.GOOGLE_PLAY, detectAppInstallSource(context))
    }
}
