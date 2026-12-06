package com.max.assistant

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.Call
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/**
 * Verifies all 12 Android 15 background voice command execution and incoming call
 * detection + announcement scenarios cleanly without fabricated data or policy violations.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class Android15VoiceAndCallDetectionTest {

    data class TestContact(val name: String, val number: String)

    private lateinit var ctx: Application

    @Before
    fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        CallStateMonitor.resetForTesting()
        CallSessionManager.resetForTesting()
        BackgroundLaunchPolicy.resetForTesting()
        BackgroundLaunchPolicy.install(ctx)
        ListenService.resetRunningStateForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxPreferenceStore(ctx).setBackgroundListeningEnabled(false)
        MaxController.init(ctx)
        MaxController.setConversation(false)
        MaxController.resetDedupForTesting()
        MaxController.setStateForTesting {
            it.copy(
                wakeWordOn = true,
                activeIncomingCall = null,
                pendingCall = null,
                pendingContacts = emptyList(),
                pendingAppChoices = emptyList(),
                errorMessage = null
            )
        }
        registerCommonDeviceApps()
    }

    @After
    fun tearDown() {
        CallStateMonitor.resetForTesting()
        CallSessionManager.resetForTesting()
        MaxController.setConversation(false)
        ListenService.resetRunningStateForTesting()
        MaxPreferenceStore(ctx).setBackgroundListeningEnabled(false)
        BackgroundLaunchPolicy.resetForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.resetDedupForTesting()
        MaxController.setStateForTesting {
            it.copy(activeIncomingCall = null)
        }
    }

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

    private fun registerCommonDeviceApps() {
        registerApp("com.google.android.youtube", "com.google.android.youtube.HomeActivity", "YouTube")
        registerApp("com.android.chrome", "com.google.android.apps.chrome.Main", "Chrome")
        registerApp("com.whatsapp", "com.whatsapp.Main", "WhatsApp")
        registerApp("com.instagram.android", "com.instagram.android.activity.MainTabActivity", "Instagram")
        registerApp("com.google.android.calculator", "com.android.calculator2.Calculator", "Calculator")
        registerApp("com.google.android.apps.maps", "com.google.android.maps.MapsActivity", "Maps")
        registerApp("com.android.settings", "com.android.settings.Settings", "Settings")

        val shadowPm = shadowOf(ctx.packageManager)
        val settingsResolve = ResolveInfo().apply {
            nonLocalizedLabel = "Settings"
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.settings"
                name = "com.android.settings.Settings"
                enabled = true
            }
        }
        shadowPm.addResolveInfoForIntent(Intent(Settings.ACTION_SETTINGS), settingsResolve)
    }

    private fun installFakeContactsProvider(contacts: List<TestContact>) {
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                val uriStr = uri.toString()
                if (uriStr.startsWith(ContactsContract.PhoneLookup.CONTENT_FILTER_URI.toString())) {
                    val lookupKey = Uri.decode(uri.lastPathSegment.orEmpty()).filter { it.isDigit() }
                    val cursor = MatrixCursor(
                        arrayOf(
                            ContactsContract.PhoneLookup.DISPLAY_NAME,
                            ContactsContract.PhoneLookup.NUMBER
                        )
                    )
                    for (c in contacts) {
                        val cDigits = c.number.filter { it.isDigit() }
                        if (lookupKey.isNotEmpty() && cDigits.endsWith(lookupKey.takeLast(10))) {
                            cursor.addRow(arrayOf(c.name, c.number))
                        }
                    }
                    return cursor
                }
                val cursor = MatrixCursor(
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER
                    )
                )
                for (c in contacts) {
                    cursor.addRow(arrayOf(c.name, c.number, c.number))
                }
                return cursor
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        provider.attachInfo(ctx, ProviderInfo().apply { authority = ContactsContract.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
    }

    @Test
    fun `1 and 3 - foreground voice commands execute all 7 target apps with Hinglish wake variations`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        assertTrue(BackgroundLaunchPolicy.isAppInForeground(ctx))
        shadowOf(ctx).clearNextStartedActivities()

        val commands = listOf(
            "MAX YouTube kholo." to "com.google.android.youtube",
            "Max. Chrome kholo." to "com.android.chrome",
            "Hey MAX, WhatsApp kholo." to "com.whatsapp",
            "MAX Instagram kholo." to "com.instagram.android",
            "MAX Calculator kholo." to "com.google.android.calculator",
            "MAX Maps kholo." to "com.google.android.apps.maps",
            "MAX Settings kholo." to "com.android.settings"
        )
        for ((spoken, expectedPkg) in commands) {
            UniversalAppLauncher.resetLaunchGuardForTesting()
            MaxController.resetDedupForTesting()
            MaxController.handleVoiceCommandForTesting(spoken)
            val launchedIntent = shadowOf(ctx).nextStartedActivity
            assertNotNull("Expected foreground launch for '$spoken'", launchedIntent)
            if (expectedPkg == "com.android.settings") {
                assertTrue(
                    launchedIntent.action == Settings.ACTION_SETTINGS ||
                        (launchedIntent.component?.packageName ?: launchedIntent.`package`) == expectedPkg
                )
            } else {
                assertEquals(expectedPkg, launchedIntent.component?.packageName ?: launchedIntent.`package`)
            }
        }
        activity.pause().stop().destroy()
    }

    @Test
    fun `2 and 3 - background voice service persists after activity leave with Start Stop Open actions and BAL opt-in prompts`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        assertEquals(ListenService.StartOutcome.Started, ListenService.start(ctx))

        val svcController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        assertTrue(ListenService.isServiceRunning())
        assertTrue(MaxPreferenceStore(ctx).isBackgroundListeningEnabled())

        val notif = ListenService.buildNotification(ctx, ListenService.currentSubtitle(ctx))
        val actionTitles = notif.actions.orEmpty().mapNotNull { it.title?.toString() }
        assertTrue(actionTitles.contains(ctx.getString(R.string.notification_action_start)))
        assertTrue(actionTitles.contains(ctx.getString(R.string.notification_action_stop)))
        assertTrue(actionTitles.contains(ctx.getString(R.string.notification_action_open_max)))
        assertTrue((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0)

        // Creator BAL opt-in bundle for notification PendingIntent on Android 15+ (API 35/36)
        val balBundle = BackgroundLaunchPolicy.createNotificationActivityOptionsBundle()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            assertNotNull(balBundle)
        }

        // User leaves app (Home / task closed) -> ListenService remains active
        activity.pause().stop().destroy()
        MaxController.onAppVisibilityChanged(inForeground = false, ctx = ctx)
        assertTrue(ListenService.isServiceRunning())
        assertTrue(MaxController.uiState.value.conversationOn)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val phrases = listOf(
                "MAX YouTube kholo." to "com.google.android.youtube",
                "MAX Chrome kholo." to "com.android.chrome",
                "MAX WhatsApp kholo." to "com.whatsapp",
                "MAX Instagram kholo." to "com.instagram.android",
                "MAX Calculator kholo." to "com.google.android.calculator",
                "MAX Maps kholo." to "com.google.android.apps.maps",
                "MAX Settings kholo." to "com.android.settings"
            )
            for ((phrase, pkg) in phrases) {
                nm.cancelAll()
                UniversalAppLauncher.resetLaunchGuardForTesting()
                MaxController.resetDedupForTesting()
                MaxController.handleVoiceCommandForTesting(phrase)
                val posted = shadowOf(nm).allNotifications
                assertTrue("Expected interactive tap-to-open notification on Android ${Build.VERSION.SDK_INT} for '$phrase'", posted.isNotEmpty())
                val launchPi = posted.first().contentIntent
                assertNotNull(launchPi)
                val targetIntent = shadowOf(launchPi).savedIntent
                if (pkg == "com.android.settings") {
                    assertTrue(
                        targetIntent.action == Settings.ACTION_SETTINGS ||
                            (targetIntent.`package` ?: targetIntent.component?.packageName) == pkg
                    )
                } else {
                    assertEquals(pkg, targetIntent.`package` ?: targetIntent.component?.packageName)
                }
            }
        }

        svcController.destroy()
    }

    @Test
    fun `4 and 5 - incoming call screening extracts tel URI number and resolves Contact name via PhoneLookup`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installFakeContactsProvider(
            listOf(
                TestContact("Rahul Verma", "+919876543210"),
                TestContact("Papa", "9811112222")
            )
        )

        val descriptor = CallSessionManager.extractDescriptorFromRaw(
            handle = Uri.parse("tel:%2B919876543210;isub=1"),
            handlePresentation = TelecomManager.PRESENTATION_ALLOWED,
            directionInt = Call.Details.DIRECTION_INCOMING,
            creationTimeMillis = 1001L
        )
        assertFalse(descriptor.isUnknownOrPrivate)
        assertEquals("+919876543210", descriptor.displayNumber)
        assertEquals("9876543210", descriptor.normalizedNumber)

        val outcome = CallSessionManager.processDescriptor(ctx, descriptor, nowMs = 5000L)
        assertTrue(outcome is CallSessionManager.ScreenCallOutcome.IncomingAccepted)
        val session = (outcome as CallSessionManager.ScreenCallOutcome.IncomingAccepted).session
        assertEquals("Rahul Verma", session.contactName)
        assertEquals("MAX: Incoming call from Rahul Verma.", session.announcementText)

        MaxController.onIncomingCallSession(ctx, session)
        assertEquals(session.callSessionId, MaxController.uiState.value.activeIncomingCall?.callSessionId)
        assertEquals("MAX: Incoming call from Rahul Verma.", MaxController.uiState.value.reply)

        // Unknown contact (valid number not saved in Contacts) announces number directly
        CallSessionManager.clearCurrentCall()
        val unsavedDescriptor = CallSessionManager.extractDescriptorFromRaw(
            handle = Uri.parse("tel:9123456780"),
            handlePresentation = TelecomManager.PRESENTATION_ALLOWED,
            directionInt = Call.Details.DIRECTION_INCOMING,
            creationTimeMillis = 2002L
        )
        val unsavedOutcome = CallSessionManager.processDescriptor(ctx, unsavedDescriptor, nowMs = 8000L)
        val unsavedSession = (unsavedOutcome as CallSessionManager.ScreenCallOutcome.IncomingAccepted).session
        assertNull(unsavedSession.contactName)
        assertEquals("MAX: Incoming call from 9123456780.", unsavedSession.announcementText)
    }

    @Test
    fun `6 - private restricted unknown and unavailable caller IDs always announce unknown number without leaking prior number`() {
        val restrictedCases = listOf(
            Uri.parse("tel:9998887776") to TelecomManager.PRESENTATION_RESTRICTED,
            Uri.parse("tel:anonymous") to TelecomManager.PRESENTATION_ALLOWED,
            null to TelecomManager.PRESENTATION_UNKNOWN,
            Uri.parse("tel:unavailable") to 5 // PRESENTATION_UNAVAILABLE
        )

        for ((index, pair) in restrictedCases.withIndex()) {
            CallSessionManager.clearCurrentCall()
            val descriptor = CallSessionManager.extractDescriptorFromRaw(
                handle = pair.first,
                handlePresentation = pair.second,
                directionInt = Call.Details.DIRECTION_INCOMING,
                creationTimeMillis = 3000L + index
            )
            assertTrue("Expected unknown/private for case $index", descriptor.isUnknownOrPrivate)
            assertEquals("", descriptor.displayNumber)
            val outcome = CallSessionManager.processDescriptor(ctx, descriptor, nowMs = 10_000L + index)
            val session = (outcome as CallSessionManager.ScreenCallOutcome.IncomingAccepted).session
            assertEquals("MAX: Incoming call from an unknown number.", session.announcementText)
            assertNull(session.contactName)
            assertFalse(session.announcementText.contains("9998887776"))
        }
    }

    @Test
    fun `7 - consecutive different calls replace state cleanly with zero stale caller carryover`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installFakeContactsProvider(
            listOf(TestContact("Amit Sharma", "9000000002"))
        )

        val call1 = CallSessionManager.processDescriptor(
            ctx,
            CallSessionManager.extractDescriptorFromRaw(
                Uri.parse("tel:9000000001"),
                TelecomManager.PRESENTATION_ALLOWED,
                Call.Details.DIRECTION_INCOMING,
                creationTimeMillis = 4001L
            ),
            nowMs = 1000L
        ) as CallSessionManager.ScreenCallOutcome.IncomingAccepted
        assertEquals("MAX: Incoming call from 9000000001.", call1.session.announcementText)

        CallStateMonitor.handleCallStateChanged(TelephonyManager.CALL_STATE_IDLE)
        assertNull(CallSessionManager.activeIncomingCall.value)
        assertNull(MaxController.uiState.value.activeIncomingCall)

        val call2 = CallSessionManager.processDescriptor(
            ctx,
            CallSessionManager.extractDescriptorFromRaw(
                null,
                TelecomManager.PRESENTATION_RESTRICTED,
                Call.Details.DIRECTION_INCOMING,
                creationTimeMillis = 4002L
            ),
            nowMs = 2000L
        ) as CallSessionManager.ScreenCallOutcome.IncomingAccepted
        assertNotEquals(call1.session.callSessionId, call2.session.callSessionId)
        assertEquals("MAX: Incoming call from an unknown number.", call2.session.announcementText)

        CallStateMonitor.handleCallStateChanged(TelephonyManager.CALL_STATE_IDLE)

        val call3 = CallSessionManager.processDescriptor(
            ctx,
            CallSessionManager.extractDescriptorFromRaw(
                Uri.parse("tel:9000000002"),
                TelecomManager.PRESENTATION_ALLOWED,
                Call.Details.DIRECTION_INCOMING,
                creationTimeMillis = 4003L
            ),
            nowMs = 3000L
        ) as CallSessionManager.ScreenCallOutcome.IncomingAccepted
        assertNotEquals(call2.session.callSessionId, call3.session.callSessionId)
        assertEquals("Amit Sharma", call3.session.contactName)
        assertEquals("MAX: Incoming call from Amit Sharma.", call3.session.announcementText)
        assertFalse(call3.session.announcementText.contains("9000000001"))
    }

    @Test
    fun `8 and 9 - duplicate callback suppression and outgoing call direction isolation`() {
        val d1 = CallSessionManager.extractDescriptorFromRaw(
            Uri.parse("tel:9812345678"),
            TelecomManager.PRESENTATION_ALLOWED,
            Call.Details.DIRECTION_INCOMING,
            creationTimeMillis = 5555L
        )
        val first = CallSessionManager.processDescriptor(ctx, d1, nowMs = 20_000L)
        assertTrue(first is CallSessionManager.ScreenCallOutcome.IncomingAccepted)

        // Second screening event for exact same call within dedup window is ignored
        val dup = CallSessionManager.processDescriptor(ctx, d1, nowMs = 20_500L)
        assertTrue(dup is CallSessionManager.ScreenCallOutcome.DuplicateIgnored)

        // Outgoing call does not overwrite active incoming call or emit incoming announcement
        val outgoing = CallSessionManager.processDescriptor(
            ctx,
            CallSessionManager.extractDescriptorFromRaw(
                Uri.parse("tel:9988776655"),
                TelecomManager.PRESENTATION_ALLOWED,
                Call.Details.DIRECTION_OUTGOING,
                creationTimeMillis = 6666L
            ),
            nowMs = 21_000L
        )
        assertTrue(outgoing is CallSessionManager.ScreenCallOutcome.OutgoingObserved)
        assertEquals(
            (first as CallSessionManager.ScreenCallOutcome.IncomingAccepted).session.callSessionId,
            CallSessionManager.activeIncomingCall.value?.callSessionId
        )
    }

    @Test
    fun `10 - call end clears active call state and restores background voice listening cleanly`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        assertEquals(ListenService.StartOutcome.Started, ListenService.start(ctx))
        val svcController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        assertTrue(MaxController.uiState.value.conversationOn)

        val accepted = CallSessionManager.processDescriptor(
            ctx,
            CallSessionManager.extractDescriptorFromRaw(
                Uri.parse("tel:9111222333"),
                TelecomManager.PRESENTATION_ALLOWED,
                Call.Details.DIRECTION_INCOMING,
                creationTimeMillis = 7777L
            ),
            nowMs = 30_000L
        ) as CallSessionManager.ScreenCallOutcome.IncomingAccepted

        MaxController.onIncomingCallSession(ctx, accepted.session)
        assertNotNull(MaxController.uiState.value.activeIncomingCall)

        // Transition OFFHOOK then IDLE
        CallStateMonitor.handleCallStateChanged(TelephonyManager.CALL_STATE_OFFHOOK)
        CallStateMonitor.handleCallStateChanged(TelephonyManager.CALL_STATE_IDLE)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(CallSessionManager.activeIncomingCall.value)
        assertNull(MaxController.uiState.value.activeIncomingCall)
        assertTrue(MaxController.uiState.value.conversationOn)
        assertTrue(ListenService.isServiceRunning())

        svcController.destroy()
        activity.destroy()
    }

    @Test
    fun `11 - denied READ_CONTACTS safely skips Contacts lookup and announces number instead`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.READ_CONTACTS)
        installFakeContactsProvider(listOf(TestContact("Papa", "9876543210")))

        val outcome = CallSessionManager.processDescriptor(
            ctx,
            CallSessionManager.extractDescriptorFromRaw(
                Uri.parse("tel:9876543210"),
                TelecomManager.PRESENTATION_ALLOWED,
                Call.Details.DIRECTION_INCOMING,
                creationTimeMillis = 8888L
            ),
            nowMs = 40_000L
        ) as CallSessionManager.ScreenCallOutcome.IncomingAccepted

        assertNull(outcome.session.contactName)
        assertEquals("MAX: Incoming call from 9876543210.", outcome.session.announcementText)
    }

    @Test
    fun `12 - manifest declares compliant CallScreeningService and PhoneState without prohibited permissions`() {
        val pkgInfo = ctx.packageManager.getPackageInfo(
            ctx.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES
        )
        val perms = pkgInfo.requestedPermissions.orEmpty().toSet()

        assertTrue(perms.contains(Manifest.permission.READ_PHONE_STATE))
        assertTrue(perms.contains(Manifest.permission.READ_CONTACTS))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE))
        assertTrue(perms.contains(Manifest.permission.RECORD_AUDIO))

        // Prohibited / restricted Google Play permissions MUST NOT exist
        assertFalse(perms.contains(Manifest.permission.READ_CALL_LOG))
        assertFalse(perms.contains(Manifest.permission.PROCESS_OUTGOING_CALLS))
        assertFalse(perms.contains(Manifest.permission.QUERY_ALL_PACKAGES))
        assertFalse(perms.contains(Manifest.permission.SYSTEM_ALERT_WINDOW))
        assertFalse(perms.contains(Manifest.permission.USE_FULL_SCREEN_INTENT))

        val screeningService: ServiceInfo? = pkgInfo.services?.firstOrNull {
            it.name.endsWith("MaxCallScreeningService")
        }
        assertNotNull("Expected MaxCallScreeningService registered in AndroidManifest", screeningService)
        assertTrue(screeningService!!.exported)
        assertEquals(Manifest.permission.BIND_SCREENING_SERVICE, screeningService.permission)

        // Ensure Watchman audits phone_state cleanly
        val auditIds = WatchmanSecurityManager.auditPermissions(ctx).map { it.id }
        assertTrue(auditIds.contains("phone_state"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertTrue(auditIds.contains("call_screening"))
        }
    }
}
