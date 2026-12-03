package com.max.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies MAX Universal App Launcher and Android platform compatibility across
 * Android 8.0 (API 26) through the latest Robolectric-supported SDK (API 35, Android 15),
 * while compiling and targeting Android 16 (SDK 36).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class UniversalAppLauncherSdkCompatTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun registerApp(pkg: String, act: String, label: String) {
        val shadowPm = shadowOf(ctx.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            enabled = true
        }
        val actInfo = ActivityInfo().apply {
            packageName = pkg
            name = act
            nonLocalizedLabel = label
            enabled = true
            applicationInfo = appInfo
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = actInfo
            nonLocalizedLabel = label
        }
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            resolveInfo
        )
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
            resolveInfo
        )
    }

    @Test
    fun `universal app discovery, compat PackageManager APIs, and launch work across Android 8 to latest SDK`() {
        registerApp("com.google.android.youtube", "HomeActivity", "YouTube")
        registerApp("com.whatsapp", "Main", "WhatsApp")

        val discovered = UniversalAppLauncher.discoverLaunchableApps(ctx)
        assertTrue(discovered.any { it.packageName == "com.google.android.youtube" })
        assertTrue(discovered.any { it.packageName == "com.whatsapp" })

        val ytOutcome = CommandRouter.handle(ctx, "Hey MAX, YouTube खोलो")
        assertTrue(ytOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (ytOutcome as CommandRouter.CommandOutcome.Handled).emotion)

        val missingOutcome = CommandRouter.handle(ctx, "UnknownSampleApp खोलो")
        assertTrue(missingOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals("यह ऐप आपके फोन में इंस्टॉल नहीं है।", (missingOutcome as CommandRouter.CommandOutcome.Handled).reply)

        // PackageManager compat helpers work both pre-Tiramisu (< 33) and Tiramisu+ (>= 33)
        val mainLauncher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        assertTrue(UniversalAppLauncher.queryActivitiesCompat(ctx.packageManager, mainLauncher, 0).isNotEmpty())
        assertTrue(UniversalAppLauncher.isIntentResolvable(ctx.packageManager, mainLauncher))
        assertNotNull(UniversalAppLauncher.getApplicationInfoCompat(ctx.packageManager, ctx.packageName, 0))
    }

    @Test
    fun `version-gated system APIs do not crash on minimum SDK 26 or newer SDKs`() {
        // TelecomManager.acceptRingingCall() (API 26+) and endCall() (API 28+) must return false safely without crashing when permission is denied
        assertFalse(PhoneActions.answerCall(ctx))
        assertFalse(PhoneActions.endCall(ctx))

        // CATEGORY_APP_FILES is API 29+; asking for Files on API 26 must degrade cleanly without crashing
        val filesOutcome = CommandRouter.handle(ctx, "Files खोलो")
        assertTrue(filesOutcome is CommandRouter.CommandOutcome.Handled)

        // ListenService foreground type guard works on API 26..29 and API 30+
        val controller = Robolectric.buildService(ListenService::class.java).create()
        val result = controller.startCommand(0, 0).get()
        assertNotNull(result)
        controller.destroy()
    }

    @Test
    fun `minSdk stays 26 and targetSdk stays 36 without QUERY_ALL_PACKAGES`() {
        val pkgInfo = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val perms = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertFalse(perms.contains(Manifest.permission.QUERY_ALL_PACKAGES))
        assertEquals(26, ctx.applicationInfo.minSdkVersion)
        assertEquals(36, ctx.applicationInfo.targetSdkVersion)
    }
}
