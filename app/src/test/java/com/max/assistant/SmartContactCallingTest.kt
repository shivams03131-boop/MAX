package com.max.assistant

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies all 9 smart contact search & safe calling scenarios:
 * 1. Papa ko call karo (direct & Dad/पापा alias)
 * 2. Mummy ko call karo (direct & Mom/मम्मी alias)
 * 3. Rahul ko call karo (Hindi & English)
 * 4. Amit ko call karo (Hindi & English)
 * 5. Two contacts with the same name (distinct CONTACT_IDs)
 * 6. One contact with multiple numbers (with Mobile/Work/Home labels)
 * 7. Contact not found (never returns row 0)
 * 8. READ_CONTACTS permission denied
 * 9. Sequential different contact searches through MaxController without stale number reuse
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class SmartContactCallingTest {

    data class FakeContactRow(
        val contactId: Long,
        val displayName: String,
        val number: String,
        val type: Int = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
        val label: String? = null
    )

    private lateinit var ctx: Application

    @Before
    fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        MaxController.init(ctx)
        MaxController.resetDedupForTesting()
        MaxController.setStateForTesting {
            it.copy(
                wakeWordOn = false,
                pendingCall = null,
                pendingContacts = emptyList(),
                pendingContactsPermission = false,
                pendingComment = null,
                pendingAppChoices = emptyList()
            )
        }
        registerDialer()
    }

    @After
    fun tearDown() {
        MaxController.setStateForTesting {
            it.copy(
                wakeWordOn = true,
                pendingCall = null,
                pendingContacts = emptyList(),
                pendingContactsPermission = false
            )
        }
        MaxController.resetDedupForTesting()
    }

    private fun registerDialer() {
        val pm = shadowOf(ctx.packageManager)
        val resolve = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.dialer"
                name = "com.android.dialer.DialActivity"
                applicationInfo = ApplicationInfo().apply { packageName = "com.android.dialer" }
            }
        }
        for (num in listOf("9000000001", "9000000002", "9000000003", "9000000004")) {
            pm.addResolveInfoForIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")), resolve)
            pm.addResolveInfoForIntent(Intent(Intent.ACTION_CALL, Uri.parse("tel:$num")), resolve)
        }
    }

    data class FakeNicknameRow(
        val contactId: Long,
        val nickname: String
    )

    private fun installContactsProvider(
        rows: List<FakeContactRow>,
        nicknames: List<FakeNicknameRow> = emptyList()
    ) {
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                if (uri == ContactsContract.Data.CONTENT_URI) {
                    val dataCursor = MatrixCursor(
                        arrayOf(
                            ContactsContract.Data.CONTACT_ID,
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.Data.DATA1,
                            ContactsContract.Data.DATA7,
                            ContactsContract.Data.DATA9
                        )
                    )
                    for (nick in nicknames) {
                        dataCursor.addRow(
                            arrayOf(
                                nick.contactId,
                                ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE,
                                nick.nickname,
                                null,
                                null
                            )
                        )
                    }
                    return dataCursor
                }
                val cursor = MatrixCursor(
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.LABEL
                    )
                )
                for (r in rows) {
                    cursor.addRow(arrayOf(r.contactId, r.displayName, r.number, r.number, r.type, r.label))
                }
                return cursor
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        val info = android.content.pm.ProviderInfo().apply {
            authority = ContactsContract.AUTHORITY
        }
        provider.attachInfo(ctx, info)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY,
            provider
        )
    }

    @Test
    fun `Cases 1 to 4 - Papa Mummy Rahul and Amit resolve their exact distinct numbers across Hindi and English`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installContactsProvider(
            listOf(
                FakeContactRow(1L, "Aaa First Contact", "1111111111"), // Trap row 0 — must NEVER be returned wrongly
                FakeContactRow(2L, "Dad", "9000000001", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(3L, "Mom", "9000000002", ContactsContract.CommonDataKinds.Phone.TYPE_HOME),
                FakeContactRow(4L, "Rahul", "9000000003", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(5L, "Amit", "9000000004", ContactsContract.CommonDataKinds.Phone.TYPE_WORK),
                FakeContactRow(6L, "Mama", "9000000005", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
            )
        )

        val papaRes = CommandRouter.handle(ctx, "Papa ko call karo") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("Dad", papaRes.displayName)
        assertEquals("9000000001", papaRes.number)

        val papaHindiRes = CommandRouter.handle(ctx, "पापा को कॉल करो") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("9000000001", papaHindiRes.number)

        val mummyRes = CommandRouter.handle(ctx, "Mummy ko call karo") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("Mom", mummyRes.displayName)
        assertEquals("9000000002", mummyRes.number)

        val mummyHindiRes = CommandRouter.handle(ctx, "मम्मी को फ़ोन लगाओ") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("9000000002", mummyHindiRes.number)

        val rahulRes = CommandRouter.handle(ctx, "Rahul ko call karo") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("Rahul", rahulRes.displayName)
        assertEquals("9000000003", rahulRes.number)

        val rahulHindiRes = CommandRouter.handle(ctx, "राहुल को कॉल करो") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("9000000003", rahulHindiRes.number)

        val amitRes = CommandRouter.handle(ctx, "Amit ko call karo") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("Amit", amitRes.displayName)
        assertEquals("9000000004", amitRes.number)

        val amitHindiRes = CommandRouter.handle(ctx, "अमित को कॉल करो") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("9000000004", amitHindiRes.number)
    }

    @Test
    fun `Case 5 - Two contacts with identical display names return disambiguation and never pick arbitrarily`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installContactsProvider(
            listOf(
                FakeContactRow(101L, "Rahul", "9811111111", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(102L, "Rahul", "9822222222", ContactsContract.CommonDataKinds.Phone.TYPE_WORK)
            )
        )

        val res = CommandRouter.handle(ctx, "Rahul ko call karo")
        assertTrue("Expected NeedsContactDisambiguation, got $res", res is CommandRouter.CommandOutcome.NeedsContactDisambiguation)
        val disambig = res as CommandRouter.CommandOutcome.NeedsContactDisambiguation
        assertEquals(2, disambig.candidates.size)
        assertNotEquals(disambig.candidates[0].contactId, disambig.candidates[1].contactId)
        assertEquals("9811111111", disambig.candidates[0].number)
        assertEquals("9822222222", disambig.candidates[1].number)
    }

    @Test
    fun `Case 6 - Single contact with multiple numbers shows all numbers with labels and lets user choose`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installContactsProvider(
            listOf(
                FakeContactRow(201L, "Papa", "9876500001", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(201L, "Papa", "9876500002", ContactsContract.CommonDataKinds.Phone.TYPE_WORK),
                // Duplicate sync entry for the same normalized number should be merged cleanly
                FakeContactRow(201L, "Papa", "+91 9876500001", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
            )
        )

        val res = CommandRouter.handle(ctx, "Papa ko call karo")
        assertTrue("Expected multiple numbers disambiguation, got $res", res is CommandRouter.CommandOutcome.NeedsContactDisambiguation)
        val candidates = (res as CommandRouter.CommandOutcome.NeedsContactDisambiguation).candidates
        assertEquals(2, candidates.size)
        assertTrue(candidates.all { it.contactId == 201L })
        assertTrue(candidates.any { it.number.contains("9876500001") && it.phoneTypeLabel.isNotBlank() })
        assertTrue(candidates.any { it.number.contains("9876500002") && it.phoneTypeLabel.isNotBlank() })
        assertEquals(
            "9876500002",
            MaxController.resolvePendingContactChoice("work", candidates)?.number
        )
    }

    @Test
    fun `Case 7 - Contact not found never falls back to first row of contacts database`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installContactsProvider(
            listOf(
                FakeContactRow(1L, "Papa", "9000000001"),
                FakeContactRow(2L, "Mummy", "9000000002")
            )
        )

        val outcome = CommandRouter.handle(ctx, "Vikram ko call karo")
        assertTrue("Expected Handled NotFound, got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
        val handled = outcome as CommandRouter.CommandOutcome.Handled
        assertEquals(HaruState.SAD, handled.emotion)
        assertFalse(handled.reply.contains("9000000001"))
        assertFalse(handled.reply.contains("Papa"))
    }

    @Test
    fun `Case 8 - Denied READ_CONTACTS never reads provider and triggers runtime permission request state`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.READ_CONTACTS)
        var providerQueried = false
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor? {
                providerQueried = true
                return null
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        provider.attachInfo(ctx, android.content.pm.ProviderInfo().apply { authority = ContactsContract.AUTHORITY })
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)

        MaxController.handleVoiceCommandForTesting("Papa ko call karo")
        assertFalse(providerQueried)
        assertNull(MaxController.uiState.value.pendingCall)
        assertTrue(MaxController.uiState.value.pendingContactsPermission)
    }

    @Test
    fun `Case 9 - Sequential voice calls through MaxController never repeat previous pending contact number`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS)
        installContactsProvider(
            listOf(
                FakeContactRow(1L, "Papa", "9000000001", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(2L, "Mummy", "9000000002", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(3L, "Rahul", "9000000003", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(4L, "Amit", "9000000004", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
            )
        )
        shadowOf(ctx).clearNextStartedActivities()

        // Step 1: User asks "Papa ko call karo" -> sets pendingCall for Papa (9000000001), waits for confirmation
        MaxController.handleVoiceCommandForTesting("Papa ko call karo")
        assertEquals("Papa", MaxController.uiState.value.pendingCall?.displayName)
        assertEquals("9000000001", MaxController.uiState.value.pendingCall?.number)
        assertNull("Call must NOT auto-dial without confirmation", shadowOf(ctx).nextStartedActivity)

        // Step 2: WITHOUT cancelling Papa, user next asks particle-less "Mummy call karo"
        // Must NOT treat it as confirmation for Papa's 9000000001!
        MaxController.handleVoiceCommandForTesting("Mummy call karo")
        assertNull("Must NOT have auto-dialed Papa's number", shadowOf(ctx).nextStartedActivity)
        assertEquals("Mummy", MaxController.uiState.value.pendingCall?.displayName)
        assertEquals("9000000002", MaxController.uiState.value.pendingCall?.number)

        // Step 3: User next asks "Rahul ko call karo" -> must resolve Rahul (9000000003)
        MaxController.handleVoiceCommandForTesting("Rahul ko call karo")
        assertEquals("Rahul", MaxController.uiState.value.pendingCall?.displayName)
        assertEquals("9000000003", MaxController.uiState.value.pendingCall?.number)

        // Step 4: User next asks "Amit ko call karo" -> must resolve Amit (9000000004)
        MaxController.handleVoiceCommandForTesting("Amit ko call karo")
        assertEquals("Amit", MaxController.uiState.value.pendingCall?.displayName)
        assertEquals("9000000004", MaxController.uiState.value.pendingCall?.number)

        // Step 5: Explicit confirmation now dials ONLY Amit's number (9000000004)
        MaxController.handleVoiceCommandForTesting("Yes")
        val dialIntent = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, dialIntent?.action)
        assertEquals("tel:9000000004", dialIntent?.dataString)
        assertNull(MaxController.uiState.value.pendingCall)
    }

    @Test
    fun `Case 10 - Particle-less phrases, Android Nickname aliases, word tier priority, and spoken direct call work`() {
        assertEquals("papa", CommandRouter.extractCallTarget("Papa call karo"))
        assertEquals("पापा", CommandRouter.extractCallTarget("पापा कॉल करो"))
        assertEquals("mummy", CommandRouter.extractCallTarget("Mummy phone lagao"))
        assertEquals("rahul", CommandRouter.extractCallTarget("Rahul ka number dial karo"))
        assertEquals("अमित", CommandRouter.extractCallTarget("अमित का नंबर लगाओ"))
        assertEquals("papa", CommandRouter.extractCallTarget("call karo Papa ko"))
        assertNull(CommandRouter.extractCallTarget("Phone खोलो"))
        assertNull(CommandRouter.extractCallTarget("phone open karo"))
        assertNull(CommandRouter.extractCallTarget("phone settings"))

        shadowOf(ctx).grantPermissions(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        installContactsProvider(
            rows = listOf(
                FakeContactRow(10L, "Rajesh Verma", "9000000001", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE),
                FakeContactRow(11L, "Amit Kumar", "9000000002", ContactsContract.CommonDataKinds.Phone.TYPE_WORK),
                FakeContactRow(12L, "Namit", "9000000003", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
            ),
            nicknames = listOf(
                FakeNicknameRow(contactId = 10L, nickname = "Papa")
            )
        )

        // Contact saved as "Rajesh Verma" with Nickname "Papa" resolves cleanly via "Papa call karo"
        val nickCall = CommandRouter.handle(ctx, "Papa call karo") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("Rajesh Verma", nickCall.displayName)
        assertEquals("9000000001", nickCall.number)

        // "Amit ko call karo" selects whole-word "Amit Kumar" without weak substring "Namit" interference
        val amitCall = CommandRouter.handle(ctx, "Amit ko call karo") as CommandRouter.CommandOutcome.NeedsCallConfirmation
        assertEquals("Amit Kumar", amitCall.displayName)
        assertEquals("9000000002", amitCall.number)

        // Spoken "direct call" places ACTION_CALL when CALL_PHONE is granted
        shadowOf(ctx).clearNextStartedActivities()
        MaxController.handleVoiceCommandForTesting("Papa call karo")
        assertEquals("9000000001", MaxController.uiState.value.pendingCall?.number)
        MaxController.handleVoiceCommandForTesting("हाँ direct call करो")
        val directIntent = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_CALL, directIntent?.action)
        assertEquals("tel:9000000001", directIntent?.dataString)
    }
}
