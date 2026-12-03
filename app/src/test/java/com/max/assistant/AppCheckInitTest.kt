package com.max.assistant

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `configureAppCheck installs variant provider and handles debug intent secret only in debug builds`() {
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
            assertEquals(syntheticSecret, getLocalDebugTokenForSetup(context))
        } else {
            assertEquals(null, prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null))
            assertEquals(null, getLocalDebugTokenForSetup(context))
        }
    }

    @Test
    fun `ensureAppCheckConfigured configures App Check when not yet initialized`() {
        assertFalse(isAppCheckConfigured())
        assertTrue(ensureAppCheckConfigured(context))
        assertTrue(isAppCheckConfigured())

        val token = getLocalDebugTokenForSetup(context)
        if (BuildConfig.DEBUG) {
            assertNotNull(token)
            assertTrue(token!!.isNotBlank())
            assertEquals(token, getLocalDebugTokenForSetup(context))
        } else {
            assertEquals(null, token)
        }
    }

    @Test
    fun `BuildConfig separates debug App Check token field from release builds`() {
        val field = runCatching {
            BuildConfig::class.java.getDeclaredField("APP_CHECK_DEBUG_TOKEN")
        }.getOrNull()
        if (BuildConfig.DEBUG) {
            assertNotNull(field)
            assertEquals("", field!!.get(null) as? String)
        } else {
            assertEquals(null, field)
        }
    }
}
