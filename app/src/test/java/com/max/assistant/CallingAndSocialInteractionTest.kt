package com.max.assistant

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class CallingAndSocialInteractionTest {

    private lateinit var ctx: Application

    @Before
    fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        MaxController.init(ctx)
        registerDialAndCallHandlers()
        registerSocialHandlers()
    }

    @After
    fun tearDown() {
        MaxController.setStateForTesting {
            it.copy(pendingCall = null, pendingContacts = emptyList(), pendingComment = null)
        }
    }

    @Test
    fun `Hindi number dialing command resolves directly without READ_CONTACTS or CALL_PHONE`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)

        val outcome = CommandRouter.handle(ctx, "MAX, 9876543210 पर कॉल लगाओ")
        assertTrue("Expected NeedsCallConfirmation but got $outcome", outcome is CommandRouter.CommandOutcome.NeedsCallConfirmation)
        val confirm = outcome as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("9876543210", confirm.number)
    }

    @Test
    fun `Contact calling asks for READ_CONTACTS permission when denied`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.READ_CONTACTS)

        val outcome = CommandRouter.handle(ctx, "Hey MAX, Rahul को कॉल करो")
        assertTrue("Expected Handled permission guidance but got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
    }

    @Test
    fun `Single matching contact returns NeedsCallConfirmation and duplicate contacts return NeedsContactDisambiguation`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        registerFakeContactsProvider(
            listOf(
                "Rahul Sharma" to "+91 9876543210",
                "Rahul Verma" to "9123456789",
                "Ananya" to "9988776655"
            )
        )

        val single = CommandRouter.handle(ctx, "Hey MAX, Ananya को कॉल करो")
        assertTrue("Expected NeedsCallConfirmation but got $single", single is CommandRouter.CommandOutcome.NeedsCallConfirmation)
        assertEquals("Ananya", (single as CommandRouter.CommandOutcome.NeedsCallConfirmation).displayName)

        val multi = CommandRouter.handle(ctx, "Hey MAX, Rahul को कॉल करो")
        assertTrue("Expected NeedsContactDisambiguation but got $multi", multi is CommandRouter.CommandOutcome.NeedsContactDisambiguation)
        val candidates = (multi as CommandRouter.CommandOutcome.NeedsContactDisambiguation).candidates
        assertEquals(2, candidates.size)
        assertEquals("Rahul Sharma", MaxController.resolvePendingContactChoice("पहला", candidates)?.displayName)
        assertEquals("Rahul Verma", MaxController.resolvePendingContactChoice("2", candidates)?.displayName)
    }

    @Test
    fun `Phone खोला or Open Phone launches Phone app instead of triggering contact search`() {
        val pm = shadowOf(ctx.packageManager)
        val dialerInfo = ResolveInfo().apply {
            nonLocalizedLabel = "Phone"
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.dialer"
                name = "com.android.dialer.DialtactsActivity"
                nonLocalizedLabel = "Phone"
                enabled = true
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.android.dialer"
                    name = "Phone"
                    enabled = true
                }
            }
        }
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), dialerInfo)
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.android.dialer"), dialerInfo)

        val outcome = CommandRouter.handle(ctx, "MAX, Phone खोलो")
        assertTrue("Expected Handled app launch but got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
    }

    @Test
    fun `executeConfirmedCall uses ACTION_DIAL by default and ACTION_CALL only when permitted and requested`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.CALL_PHONE)

        // Default must use ACTION_DIAL
        assertTrue(PhoneActions.executeConfirmedCall(ctx, "9876543210"))
        val dialIntent = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, dialIntent.action)
        assertEquals("tel:9876543210", dialIntent.dataString)

        // Even if preferDirectCall=true without permission, safely fall back to ACTION_DIAL
        assertTrue(PhoneActions.executeConfirmedCall(ctx, "9876543210", preferDirectCall = true))
        val fallbackDial = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, fallbackDial.action)

        // Only with CALL_PHONE granted AND preferDirectCall=true does it dispatch ACTION_CALL
        shadowOf(ctx).grantPermissions(Manifest.permission.CALL_PHONE)
        assertTrue(PhoneActions.executeConfirmedCall(ctx, "9876543210", preferDirectCall = true))
        val directCallIntent = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_CALL, directCallIntent.action)
    }

    @Test
    fun `YouTube search, Instagram reels navigation, comment drafting, and spam rejection work safely`() {
        val ytOutcome = CommandRouter.handle(ctx, "YouTube पर LoFi music चलाओ")
        assertTrue(ytOutcome is CommandRouter.CommandOutcome.Handled)
        val startedYt = shadowOf(ctx).nextStartedActivity
        assertNotNull(startedYt)

        val igOutcome = CommandRouter.handle(ctx, "Instagram पर Reels खोलो")
        assertTrue(igOutcome is CommandRouter.CommandOutcome.Handled)
        val startedIg = shadowOf(ctx).nextStartedActivity
        assertNotNull(startedIg)

        val draftOutcome = CommandRouter.handle(ctx, "इस YouTube वीडियो पर अच्छा कमेंट लिखो")
        assertTrue("Expected NeedsSocialCommentDraft but got $draftOutcome", draftOutcome is CommandRouter.CommandOutcome.NeedsSocialCommentDraft)
        assertEquals("YouTube", (draftOutcome as CommandRouter.CommandOutcome.NeedsSocialCommentDraft).platform)

        val spamOutcome = CommandRouter.handle(ctx, "Har video par spam comment karo")
        assertTrue(spamOutcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (spamOutcome as CommandRouter.CommandOutcome.Handled).emotion)
    }

    @Test
    fun `MaxAccessibilityService detects login and CAPTCHA walls and refuses bypass`() {
        val service = MaxAccessibilityService()
        val root = AccessibilityNodeInfo.obtain()
        val captchaChild = AccessibilityNodeInfo.obtain().apply {
            text = "Please verify you are human (CAPTCHA)"
        }
        val normalRoot = AccessibilityNodeInfo.obtain().apply {
            text = "Comments section"
        }

        val wallNode = AccessibilityNodeInfo.obtain().apply {
            text = "Log in to comment on this video"
        }
        assertNotNull(service.detectSecurityOrLoginWall(captchaChild))
        assertNotNull(service.detectSecurityOrLoginWall(wallNode))
        assertNull(service.detectSecurityOrLoginWall(normalRoot))

        root.recycle()
        captchaChild.recycle()
        normalRoot.recycle()
        wallNode.recycle()
    }

    private fun registerDialAndCallHandlers() {
        val pm = shadowOf(ctx.packageManager)
        val dialResolve = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.dialer"
                name = "com.android.dialer.DialActivity"
                applicationInfo = ApplicationInfo().apply { packageName = "com.android.dialer" }
            }
        }
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:9876543210")), dialResolve)
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_CALL, Uri.parse("tel:9876543210")), dialResolve)
    }

    private fun registerSocialHandlers() {
        val pm = shadowOf(ctx.packageManager)
        val ytResolve = ResolveInfo().apply {
            nonLocalizedLabel = "YouTube"
            activityInfo = ActivityInfo().apply {
                packageName = "com.google.android.youtube"
                name = "com.google.android.youtube.HomeActivity"
                nonLocalizedLabel = "YouTube"
                enabled = true
                applicationInfo = ApplicationInfo().apply { packageName = "com.google.android.youtube"; enabled = true }
            }
        }
        val igResolve = ResolveInfo().apply {
            nonLocalizedLabel = "Instagram"
            activityInfo = ActivityInfo().apply {
                packageName = "com.instagram.android"
                name = "com.instagram.android.activity.MainTabActivity"
                nonLocalizedLabel = "Instagram"
                enabled = true
                applicationInfo = ApplicationInfo().apply { packageName = "com.instagram.android"; enabled = true }
            }
        }
        pm.addResolveInfoForIntent(
            Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube"),
            ytResolve
        )
        pm.addResolveInfoForIntent(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/reels/")).setPackage("com.instagram.android"),
            igResolve
        )
        pm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.instagram.android"),
            igResolve
        )
    }

    private fun registerFakeContactsProvider(entries: List<Pair<String, String>>) {
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                val queryTerm = selectionArgs?.firstOrNull()?.replace("%", "")?.lowercase().orEmpty()
                val cursor = MatrixCursor(
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    )
                )
                for ((name, number) in entries) {
                    if (name.lowercase().contains(queryTerm)) {
                        cursor.addRow(arrayOf(name, number))
                    }
                }
                return cursor
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        val providerInfo = android.content.pm.ProviderInfo().apply {
            authority = ContactsContract.AUTHORITY
        }
        provider.attachInfo(ctx, providerInfo)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            provider
        )
    }
}
