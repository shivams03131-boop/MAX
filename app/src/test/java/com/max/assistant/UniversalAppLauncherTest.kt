package com.max.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UniversalAppLauncherTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun sampleInstalledApps(): List<UniversalAppLauncher.InstalledAppInfo> = listOf(
        UniversalAppLauncher.InstalledAppInfo("com.google.android.youtube", "HomeActivity", "YouTube"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.youtube.music", "MusicActivity", "YouTube Music"),
        UniversalAppLauncher.InstalledAppInfo("com.android.chrome", "Main", "Chrome"),
        UniversalAppLauncher.InstalledAppInfo("com.whatsapp", "Main", "WhatsApp"),
        UniversalAppLauncher.InstalledAppInfo("com.instagram.android", "MainActivity", "Instagram"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.calculator", "Calculator", "Calculator"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.maps", "MapsActivity", "Maps"),
        UniversalAppLauncher.InstalledAppInfo("com.android.settings", "Settings", "Settings"),
        UniversalAppLauncher.InstalledAppInfo("com.android.camera2", "CameraActivity", "Camera"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.photos", "PhotosActivity", "Gallery"),
        UniversalAppLauncher.InstalledAppInfo("com.android.vending", "AssetBrowserActivity", "Play Store"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.dialer", "DialtactsActivity", "Phone"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.messaging", "ConversationListActivity", "Messages"),
        UniversalAppLauncher.InstalledAppInfo("com.canva.editor", "CanvaActivity", "Canva"),
        UniversalAppLauncher.InstalledAppInfo("com.zeptoconsumerapp", "MainActivity", "Zepto"),
        UniversalAppLauncher.InstalledAppInfo("com.grofers.customerapp", "SplashActivity", "Blinkit"),
        UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.nbu.paisa.user", "Main", "Google Pay"),
        UniversalAppLauncher.InstalledAppInfo("in.amazon.mShop.android.shopping", "PayActivity", "Amazon Pay")
    )

    private fun registerLauncherApp(
        pkg: String,
        act: String,
        label: String,
        enabled: Boolean = true,
        category: String = Intent.CATEGORY_LAUNCHER
    ) {
        val shadowPm = shadowOf(ctx.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            this.enabled = enabled
        }
        val actInfo = ActivityInfo().apply {
            packageName = pkg
            name = act
            nonLocalizedLabel = label
            this.enabled = enabled
            this.applicationInfo = appInfo
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = actInfo
            nonLocalizedLabel = label
        }
        val queryIntent = Intent(Intent.ACTION_MAIN).addCategory(category)
        shadowPm.addResolveInfoForIntent(queryIntent, resolveInfo)

        if (category == Intent.CATEGORY_LAUNCHER) {
            val pkgIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            shadowPm.addResolveInfoForIntent(pkgIntent, resolveInfo)
            val explicitIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(pkg, act)
            shadowPm.addResolveInfoForIntent(explicitIntent, resolveInfo)
        }
        if (!enabled) {
            ctx.packageManager.setComponentEnabledSetting(
                ComponentName(pkg, act),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    @Test
    fun `manifest targets Android 15 without QUERY_ALL_PACKAGES permission`() {
        val pkgInfo = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val permissions = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertFalse("Must not request QUERY_ALL_PACKAGES", permissions.contains(Manifest.permission.QUERY_ALL_PACKAGES))
        assertTrue(ctx.applicationInfo.targetSdkVersion >= 35)
    }

    @Test
    fun `discoverLaunchableApps discovers enabled, disabled, and INFO-only apps`() {
        registerLauncherApp("com.example.youtube", "Main", "YouTube", enabled = true)
        registerLauncherApp("com.example.disabled", "Main", "DisabledApp", enabled = false)
        registerLauncherApp("com.example.infoonly", "InfoAct", "InfoTool", enabled = true, category = Intent.CATEGORY_INFO)

        val discovered = UniversalAppLauncher.discoverLaunchableApps(ctx)
        assertTrue(discovered.any { it.packageName == "com.example.youtube" && it.isEnabled && it.hasLauncherActivity })
        assertTrue(discovered.any { it.packageName == "com.example.disabled" && !it.isEnabled })
        assertTrue(discovered.any { it.packageName == "com.example.infoonly" && !it.hasLauncherActivity })
    }

    @Test
    fun `matchApps resolves core 12 apps, phonetic Hindi spellings, typos, and rejects unrelated queries`() {
        val apps = sampleInstalledApps()

        val expectedMatches = mapOf(
            "YouTube" to "com.google.android.youtube",
            "यूट्यूब" to "com.google.android.youtube",
            "Chrome" to "com.android.chrome",
            "क्रोम" to "com.android.chrome",
            "WhatsApp" to "com.whatsapp",
            "व्हाट्सएप" to "com.whatsapp",
            "Instagram" to "com.instagram.android",
            "Calculator" to "com.google.android.calculator",
            "caluclator" to "com.google.android.calculator",
            "Google Maps" to "com.google.android.apps.maps",
            "गूगल मैप्स" to "com.google.android.apps.maps",
            "Settings" to "com.android.settings",
            "Camera" to "com.android.camera2",
            "Gallery" to "com.google.android.apps.photos",
            "Play Store" to "com.android.vending",
            "प्ले स्टोर" to "com.android.vending",
            "Phone" to "com.google.android.dialer",
            "Messages" to "com.google.android.apps.messaging",
            // Unseen phonetic Hindi transliteration
            "कैनवा" to "com.canva.editor",
            "ज़ेप्टो" to "com.zeptoconsumerapp",
            "ब्लिंकिट" to "com.grofers.customerapp"
        )

        for ((query, expectedPkg) in expectedMatches) {
            val res = UniversalAppLauncher.matchApps(query, apps)
            assertTrue("Expected ExactOrBest for '$query' but got $res", res is UniversalAppLauncher.MatchDecision.ExactOrBest)
            assertEquals("Wrong package for '$query'", expectedPkg, (res as UniversalAppLauncher.MatchDecision.ExactOrBest).app.packageName)
        }

        // Must never guess an unrelated app for an unknown app name
        assertEquals(UniversalAppLauncher.MatchDecision.NoMatch, UniversalAppLauncher.matchApps("ZylophoneStudio", apps))
        assertEquals(UniversalAppLauncher.MatchDecision.NoMatch, UniversalAppLauncher.matchApps("FakeRandomApp", apps))
    }

    @Test
    fun `matchApps disambiguates when multiple apps closely match a generic query`() {
        val apps = sampleInstalledApps()
        val payDecision = UniversalAppLauncher.matchApps("pay", apps)
        assertTrue("Expected Ambiguous for 'pay' but got $payDecision", payDecision is UniversalAppLauncher.MatchDecision.Ambiguous)
        val choices = (payDecision as UniversalAppLauncher.MatchDecision.Ambiguous).candidates
        assertEquals(2, choices.size)
        assertTrue(choices.any { it.displayLabel == "Google Pay" })
        assertTrue(choices.any { it.displayLabel == "Amazon Pay" })

        val uiChoices = choices.map {
            UniversalAppLauncher.AppChoice(it.displayLabel, it.packageName, it.activityName)
        }
        assertEquals("Google Pay", MaxController.resolvePendingAppChoice("पहला", uiChoices)?.label)
        assertEquals("Amazon Pay", MaxController.resolvePendingAppChoice("2", uiChoices)?.label)
        assertEquals("Amazon Pay", MaxController.resolvePendingAppChoice("amazon pay", uiChoices)?.label)
    }

    @Test
    fun `CommandRouter executes all Hindi, Hinglish, and English launch commands locally and handles disabled or missing apps`() {
        registerLauncherApp("com.google.android.youtube", "HomeActivity", "YouTube")
        registerLauncherApp("com.android.chrome", "Main", "Chrome")
        registerLauncherApp("com.whatsapp", "Main", "WhatsApp")
        registerLauncherApp("com.instagram.android", "Main", "Instagram")
        registerLauncherApp("com.google.android.calculator", "Calc", "Calculator")
        registerLauncherApp("com.google.android.apps.maps", "Maps", "Maps")
        registerLauncherApp("com.android.settings", "Settings", "Settings")
        registerLauncherApp("com.android.camera2", "Cam", "Camera")
        registerLauncherApp("com.android.gallery3d", "Gal", "Gallery")
        registerLauncherApp("com.android.vending", "Play", "Play Store")
        registerLauncherApp("com.google.android.dialer", "Phone", "Phone")
        registerLauncherApp("com.google.android.apps.messaging", "Msg", "Messages")
        registerLauncherApp("com.example.disabled", "Main", "OldBrowser", enabled = false)
        registerLauncherApp("com.example.nolauncher", "InfoAct", "BackgroundTool", enabled = true, category = Intent.CATEGORY_INFO)

        val localCommands = listOf(
            "Hey MAX, YouTube खोलो",
            "MAX, Chrome ओपन करो",
            "WhatsApp खोलो",
            "Instagram चलाओ",
            "Calculator खोलो",
            "Google Maps खोलो",
            "Settings खोलो",
            "Camera खोलो",
            "Gallery खोलो",
            "Play Store खोलो",
            "Phone खोलो",
            "Messages खोलो",
            "Open YouTube",
            "YouTube kholo",
            "YouTube chalao",
            "YouTube open karo"
        )

        for (cmd in localCommands) {
            val outcome = CommandRouter.handle(ctx, cmd)
            assertTrue("Command '$cmd' should resolve locally without Gemini, got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
            assertEquals("Command '$cmd' should succeed", HaruState.HAPPY, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
        }

        // Disabled app handled gracefully
        val disabledOutcome = CommandRouter.handle(ctx, "OldBrowser खोलो")
        assertTrue(disabledOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (disabledOutcome as CommandRouter.CommandOutcome.Handled).emotion)
        assertTrue(disabledOutcome.reply.contains("disabled"))

        // App without normal launcher activity handled gracefully without crash
        val noLauncherOutcome = CommandRouter.handle(ctx, "BackgroundTool खोलो")
        assertTrue(noLauncherOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (noLauncherOutcome as CommandRouter.CommandOutcome.Handled).emotion)

        // Uninstalled app gives exact Hindi feedback
        val notInstalledOutcome = CommandRouter.handle(ctx, "FakeUnknownApp खोलो")
        assertTrue(notInstalledOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals("यह ऐप आपके फोन में इंस्टॉल नहीं है।", (notInstalledOutcome as CommandRouter.CommandOutcome.Handled).reply)

        // General question still goes to Gemini instead of false NotInstalled
        val geminiQuery = CommandRouter.handle(ctx, "Start explaining quantum physics")
        assertEquals(CommandRouter.CommandOutcome.NotACommand, geminiQuery)
    }

    @Test
    fun `CommandRouter handles phone-context phrasing, Facebook, Spotify, and arbitrary user-installed apps locally`() {
        registerLauncherApp("com.google.android.calculator", "Calc", "Calculator")
        registerLauncherApp("com.facebook.katana", "LoginActivity", "Facebook")
        registerLauncherApp("com.spotify.music", "MainActivity", "Spotify")
        registerLauncherApp("com.zerodha.kite3", "MainActivity", "Kite Zerodha")

        val commands = listOf(
            "Hey MAX, मेरे फोन में Calculator खोलो.",
            "Hey MAX, Facebook खोल दो.",
            "Hey MAX, Spotify चालू करो.",
            "Hey MAX, स्पॉटिफाई चलाओ",
            "Hey MAX, काईट खोलो",
            "Launch Kite Zerodha"
        )

        for (cmd in commands) {
            val outcome = CommandRouter.handle(ctx, cmd)
            assertTrue("Command '$cmd' should resolve locally, got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
            assertEquals("Command '$cmd' should succeed", HaruState.HAPPY, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
        }
    }

    @Test
    fun `CommandRouter lists and searches installed apps locally without Gemini`() {
        registerLauncherApp("com.google.android.youtube", "HomeActivity", "YouTube")
        registerLauncherApp("com.google.android.apps.photos", "PhotosActivity", "Google Photos")
        registerLauncherApp("com.whatsapp", "Main", "WhatsApp")

        val listQueries = listOf(
            "Hey MAX, installed apps की list दिखाओ.",
            "MAX, मेरे फोन में कौन-कौन से ऐप हैं?",
            "MAX, इंस्टॉल किए गए ऐप दिखाओ."
        )

        for (q in listQueries) {
            val outcome = CommandRouter.handle(ctx, q)
            assertTrue("Query '$q' should return ShowInstalledApps, got $outcome", outcome is CommandRouter.CommandOutcome.ShowInstalledApps)
            val listOutcome = outcome as CommandRouter.CommandOutcome.ShowInstalledApps
            assertTrue("Expected discovered apps >= 3", listOutcome.apps.size >= 3)
            assertEquals("", listOutcome.initialQuery)
            assertTrue("Reply should speak discovered labels", listOutcome.reply.contains("YouTube"))
        }

        val searchOutcome = CommandRouter.handle(ctx, "Search apps for Photo")
        assertTrue(searchOutcome is CommandRouter.CommandOutcome.ShowInstalledApps)
        val filtered = searchOutcome as CommandRouter.CommandOutcome.ShowInstalledApps
        assertEquals("photo", filtered.initialQuery.lowercase())
        assertTrue(filtered.apps.any { it.packageName == "com.google.android.apps.photos" })
    }

    @Test
    fun `UniversalAppLauncher duplicate launch cooldown prevents rapid double launches`() {
        UniversalAppLauncher.resetLaunchGuardForTesting()
        assertFalse(UniversalAppLauncher.shouldBlockDuplicateLaunch("com.spotify.music", nowMs = 1000L))
        UniversalAppLauncher.recordAppLaunch("com.spotify.music", nowMs = 1000L)

        // Repeated call within cooldown window is blocked
        assertTrue(UniversalAppLauncher.shouldBlockDuplicateLaunch("com.spotify.music", nowMs = 1500L))
        // Different package is allowed
        assertFalse(UniversalAppLauncher.shouldBlockDuplicateLaunch("com.whatsapp", nowMs = 1500L))
        // Same package after cooldown window is allowed again
        assertFalse(UniversalAppLauncher.shouldBlockDuplicateLaunch("com.spotify.music", nowMs = 2500L))
        UniversalAppLauncher.resetLaunchGuardForTesting()
    }

    @Test
    fun `Natural Hinglish verbs and Hindi-locale OEM app labels match reliably`() {
        assertEquals("chrome", CommandRouter.extractAppToOpen("chrome open kar"))
        assertEquals("whatsapp", CommandRouter.extractAppToOpen("whatsapp chalu kar"))
        assertEquals("instagram", CommandRouter.extractAppToOpen("instagram khol de"))
        assertEquals("calculator", CommandRouter.extractAppToOpen("calculator start kar"))
        assertEquals("maps", CommandRouter.extractAppToOpen("maps को खोलो"))
        assertEquals("facebook", CommandRouter.extractAppToOpen("facebook ऐप को खोलो"))
        assertEquals("क्रोम", CommandRouter.extractAppToOpen("ओपन करो क्रोम"))

        // Phone running in Hindi OS locale where PackageManager exposes Devanagari labels
        val hindiLocaleApps = listOf(
            UniversalAppLauncher.InstalledAppInfo("com.android.mms", "MmsActivity", "संदेश"),
            UniversalAppLauncher.InstalledAppInfo("com.android.dialer", "DialerActivity", "फ़ोन"),
            UniversalAppLauncher.InstalledAppInfo("com.android.settings", "SettingsActivity", "सेटिंग्स"),
            UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.maps", "MapsActivity", "मैप्स")
        )

        val msgMatch = UniversalAppLauncher.matchApps("messages", hindiLocaleApps)
        assertTrue(msgMatch is UniversalAppLauncher.MatchDecision.ExactOrBest)
        assertEquals("com.android.mms", (msgMatch as UniversalAppLauncher.MatchDecision.ExactOrBest).app.packageName)

        val phoneMatch = UniversalAppLauncher.matchApps("phone", hindiLocaleApps)
        assertTrue(phoneMatch is UniversalAppLauncher.MatchDecision.ExactOrBest)
        assertEquals("com.android.dialer", (phoneMatch as UniversalAppLauncher.MatchDecision.ExactOrBest).app.packageName)

        val settingsMatch = UniversalAppLauncher.matchApps("settings", hindiLocaleApps)
        assertTrue(settingsMatch is UniversalAppLauncher.MatchDecision.ExactOrBest)
        assertEquals("com.android.settings", (settingsMatch as UniversalAppLauncher.MatchDecision.ExactOrBest).app.packageName)

        val calcHindiMatch = UniversalAppLauncher.matchApps("calculator", listOf(
            UniversalAppLauncher.InstalledAppInfo("com.google.android.calculator", "CalcAct", "गणक")
        ))
        assertTrue(calcHindiMatch is UniversalAppLauncher.MatchDecision.ExactOrBest)
        assertEquals("com.google.android.calculator", (calcHindiMatch as UniversalAppLauncher.MatchDecision.ExactOrBest).app.packageName)

        val mapsHindiMatch = UniversalAppLauncher.matchApps("google maps", listOf(
            UniversalAppLauncher.InstalledAppInfo("com.google.android.apps.maps", "MapsAct", "मानचित्र")
        ))
        assertTrue(mapsHindiMatch is UniversalAppLauncher.MatchDecision.ExactOrBest)
        assertEquals("com.google.android.apps.maps", (mapsHindiMatch as UniversalAppLauncher.MatchDecision.ExactOrBest).app.packageName)
    }

    @Test
    fun `canonical package probing, Unicode directional marks, and explicit package IDs resolve accurately`() {
        val shadowPm = shadowOf(ctx.packageManager)

        // Register WhatsApp ONLY on package-scoped MAIN/LAUNCHER query (simulating global list omission)
        val waAppInfo = ApplicationInfo().apply {
            packageName = "com.whatsapp"
            name = "WhatsApp"
            enabled = true
        }
        val waActInfo = ActivityInfo().apply {
            packageName = "com.whatsapp"
            name = "com.whatsapp.Main"
            nonLocalizedLabel = "WhatsApp\u200E"
            enabled = true
            applicationInfo = waAppInfo
        }
        val waResolve = ResolveInfo().apply {
            activityInfo = waActInfo
            nonLocalizedLabel = "WhatsApp\u200E"
        }
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.whatsapp"),
            waResolve
        )

        val discovered = UniversalAppLauncher.discoverLaunchableApps(ctx)
        val waEntry = discovered.firstOrNull { it.packageName == "com.whatsapp" }
        assertTrue("WhatsApp should be discovered via canonical package probing", waEntry != null)
        assertEquals("WhatsApp", waEntry?.displayLabel)

        val foreground = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java)
            .create().start().resume()

        // Explicit package-ID command works directly
        val pkgOutcome = CommandRouter.handle(ctx, "Open com.whatsapp")
        assertTrue("Expected Handled for Open com.whatsapp, got $pkgOutcome", pkgOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (pkgOutcome as CommandRouter.CommandOutcome.Handled).emotion)

        foreground.pause().stop().destroy()

        // Conversational prefix and Hinglish phrasing work
        assertEquals("youtube", CommandRouter.extractAppToOpen("Can you open YouTube please"))
        assertEquals("instagram", CommandRouter.extractAppToOpen("Instagram खोल दो."))
        assertEquals("chrome", CommandRouter.extractAppToOpen("Chrome open karo."))
        assertEquals("google maps", CommandRouter.extractAppToOpen("Google Maps खोलो."))
        assertEquals("spotify", CommandRouter.extractPlayStoreInstallQuery("Install Spotify"))
        assertEquals("telegram", CommandRouter.extractPlayStoreInstallQuery("Play Store में Telegram डाउनलोड करो"))
    }

    @Test
    fun `Play Store fallback resolves only when market handler is installed and never fakes app installed`() {
        // Without Play Store installed on device, buildPlayStoreFallbackIntent returns null
        assertEquals(null, UniversalAppLauncher.buildPlayStoreFallbackIntent(ctx, "Spotify"))

        val shadowPm = shadowOf(ctx.packageManager)
        val vendingResolve = ResolveInfo().apply {
            nonLocalizedLabel = "Play Store"
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.vending"
                name = "com.android.vending.AssetBrowserActivity"
                enabled = true
            }
        }
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=com.spotify.music"))
                .setPackage("com.android.vending"),
            vendingResolve
        )
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=UnknownAppX&c=apps"))
                .setPackage("com.android.vending"),
            vendingResolve
        )

        val knownStoreIntent = UniversalAppLauncher.buildPlayStoreFallbackIntent(ctx, "Spotify")
        assertTrue(knownStoreIntent != null)
        assertEquals("market://details?id=com.spotify.music", knownStoreIntent?.dataString)

        val searchStoreIntent = UniversalAppLauncher.buildPlayStoreFallbackIntent(ctx, "UnknownAppX")
        assertTrue(searchStoreIntent != null)
        assertTrue(searchStoreIntent?.dataString?.contains("market://search") == true)

        val foreground = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java)
            .create().start().resume()

        // Uninstalled app open command still reports NotInstalled and exposes fallback query instead of false success
        val openMissing = CommandRouter.handle(ctx, "Open Spotify")
        assertTrue(openMissing is CommandRouter.CommandOutcome.Handled)
        val handledMissing = openMissing as CommandRouter.CommandOutcome.Handled
        assertEquals(HaruState.SAD, handledMissing.emotion)
        assertEquals("spotify", handledMissing.playStoreFallbackQuery)

        // Explicit install command opens Play Store
        val installOutcome = CommandRouter.handle(ctx, "Install Spotify")
        assertTrue("Expected Handled for Install Spotify, got $installOutcome", installOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (installOutcome as CommandRouter.CommandOutcome.Handled).emotion)

        foreground.pause().stop().destroy()
    }
}
