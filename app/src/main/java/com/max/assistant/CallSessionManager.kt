package com.max.assistant

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe manager for Android Telecom incoming/outgoing call detection,
 * handle URI + presentation parsing, permission-gated Contacts lookup,
 * duplicate event suppression, per-call session isolation, and call-end cleanup.
 */
object CallSessionManager {

    enum class CallDirection {
        INCOMING,
        OUTGOING,
        UNKNOWN
    }

    enum class CallerPresentation {
        ALLOWED,
        RESTRICTED,
        UNKNOWN,
        PAYPHONE,
        UNAVAILABLE
    }

    data class ParsedCallDescriptor(
        val direction: CallDirection,
        val rawHandleUri: String?,
        val displayNumber: String,
        val normalizedNumber: String,
        val presentation: CallerPresentation,
        val isUnknownOrPrivate: Boolean,
        val creationTimeMillis: Long = 0L
    )

    data class IncomingCallState(
        val callSessionId: String,
        val direction: CallDirection,
        val rawHandle: String?,
        val displayNumber: String,
        val normalizedNumber: String,
        val contactName: String?,
        val presentation: CallerPresentation,
        val isUnknownOrPrivate: Boolean,
        val announcementText: String,
        val detectedAtMs: Long,
        val creationTimeMillis: Long = 0L
    )

    sealed interface ScreenCallOutcome {
        data class IncomingAccepted(val session: IncomingCallState) : ScreenCallOutcome
        data class DuplicateIgnored(val activeSessionId: String) : ScreenCallOutcome
        data class OutgoingObserved(val descriptor: ParsedCallDescriptor) : ScreenCallOutcome
    }

    private const val PRESENTATION_UNAVAILABLE_COMPAT = 5
    private const val DUPLICATE_EVENT_WINDOW_MS = 4_000L

    private val UNKNOWN_SENTINELS = setOf(
        "unknown",
        "private",
        "private number",
        "restricted",
        "unavailable",
        "anonymous",
        "blocked",
        "withheld",
        "payphone",
        "unknown number",
        "-1",
        "-2",
        "-3"
    )

    private val sessionSeq = AtomicLong(0L)
    private val lock = Any()

    private val _activeIncomingCall = MutableStateFlow<IncomingCallState?>(null)
    val activeIncomingCall: StateFlow<IncomingCallState?> = _activeIncomingCall.asStateFlow()

    private var lastDedupKey: String = ""
    private var lastDedupAtMs: Long = 0L
    private var lastCreationTimeMs: Long = 0L
    private var lastOutgoingCall: ParsedCallDescriptor? = null

    fun processTelecomCallDetails(
        ctx: Context,
        callDetails: Call.Details,
        nowMs: Long = System.currentTimeMillis()
    ): ScreenCallOutcome {
        val descriptor = extractDescriptor(callDetails)
        return processDescriptor(ctx, descriptor, nowMs)
    }

    fun processDescriptor(
        ctx: Context,
        descriptor: ParsedCallDescriptor,
        nowMs: Long = System.currentTimeMillis()
    ): ScreenCallOutcome {
        if (descriptor.direction == CallDirection.OUTGOING) {
            synchronized(lock) {
                lastOutgoingCall = descriptor
            }
            return ScreenCallOutcome.OutgoingObserved(descriptor)
        }

        val resolvedContactName = if (!descriptor.isUnknownOrPrivate && descriptor.displayNumber.isNotBlank()) {
            resolveContactNameForNumber(ctx, descriptor.displayNumber)
        } else {
            null
        }

        val announcement = buildAnnouncementText(
            contactName = resolvedContactName,
            displayNumber = descriptor.displayNumber,
            isUnknownOrPrivate = descriptor.isUnknownOrPrivate
        )

        val dedupKey = if (descriptor.isUnknownOrPrivate) {
            "UNKNOWN:${descriptor.presentation.name}"
        } else {
            "NUM:${descriptor.normalizedNumber.ifBlank { descriptor.displayNumber }}"
        }

        synchronized(lock) {
            val current = _activeIncomingCall.value
            val sameCreationTime = descriptor.creationTimeMillis > 0L &&
                lastCreationTimeMs > 0L &&
                descriptor.creationTimeMillis == lastCreationTimeMs
            val withinWindow = (nowMs - lastDedupAtMs) in 0L until DUPLICATE_EVENT_WINDOW_MS

            if (current != null && dedupKey == lastDedupKey && (sameCreationTime || withinWindow)) {
                return ScreenCallOutcome.DuplicateIgnored(current.callSessionId)
            }

            // Always create a fresh session and clear any prior caller identity completely.
            val session = IncomingCallState(
                callSessionId = "call-${sessionSeq.incrementAndGet()}-${UUID.randomUUID().toString().take(8)}",
                direction = descriptor.direction,
                rawHandle = descriptor.rawHandleUri,
                displayNumber = if (descriptor.isUnknownOrPrivate) "" else descriptor.displayNumber,
                normalizedNumber = if (descriptor.isUnknownOrPrivate) "" else descriptor.normalizedNumber,
                contactName = if (descriptor.isUnknownOrPrivate) null else resolvedContactName,
                presentation = descriptor.presentation,
                isUnknownOrPrivate = descriptor.isUnknownOrPrivate,
                announcementText = announcement,
                detectedAtMs = nowMs,
                creationTimeMillis = descriptor.creationTimeMillis
            )

            lastDedupKey = dedupKey
            lastDedupAtMs = nowMs
            lastCreationTimeMs = descriptor.creationTimeMillis
            _activeIncomingCall.value = session
            return ScreenCallOutcome.IncomingAccepted(session)
        }
    }

    fun clearCurrentCall() {
        synchronized(lock) {
            _activeIncomingCall.value = null
            lastDedupKey = ""
            lastDedupAtMs = 0L
            lastCreationTimeMs = 0L
        }
    }

    fun getLastOutgoingCallForTesting(): ParsedCallDescriptor? = synchronized(lock) { lastOutgoingCall }

    internal fun resetForTesting() {
        synchronized(lock) {
            _activeIncomingCall.value = null
            lastDedupKey = ""
            lastDedupAtMs = 0L
            lastCreationTimeMs = 0L
            lastOutgoingCall = null
        }
    }

    fun extractDescriptor(callDetails: Call.Details): ParsedCallDescriptor {
        val directionInt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            callDetails.callDirection
        } else {
            -1
        }
        val creationTime = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            callDetails.creationTimeMillis
        } else {
            0L
        }
        return extractDescriptorFromRaw(
            handle = callDetails.handle,
            handlePresentation = callDetails.handlePresentation,
            directionInt = directionInt,
            creationTimeMillis = creationTime
        )
    }

    fun extractDescriptorFromRaw(
        handle: Uri?,
        handlePresentation: Int,
        directionInt: Int,
        creationTimeMillis: Long = 0L
    ): ParsedCallDescriptor {
        val direction = when (directionInt) {
            Call.Details.DIRECTION_INCOMING -> CallDirection.INCOMING
            Call.Details.DIRECTION_OUTGOING -> CallDirection.OUTGOING
            else -> CallDirection.UNKNOWN
        }
        val presentation = when (handlePresentation) {
            TelecomManager.PRESENTATION_ALLOWED -> CallerPresentation.ALLOWED
            TelecomManager.PRESENTATION_RESTRICTED -> CallerPresentation.RESTRICTED
            TelecomManager.PRESENTATION_UNKNOWN -> CallerPresentation.UNKNOWN
            TelecomManager.PRESENTATION_PAYPHONE -> CallerPresentation.PAYPHONE
            PRESENTATION_UNAVAILABLE_COMPAT -> CallerPresentation.UNAVAILABLE
            else -> CallerPresentation.UNKNOWN
        }

        val rawUriString = handle?.toString()
        val decodedTarget = decodeHandleNumber(handle)

        val isBlockedByPresentation = presentation == CallerPresentation.RESTRICTED ||
            presentation == CallerPresentation.UNKNOWN ||
            presentation == CallerPresentation.UNAVAILABLE

        val isSentinel = decodedTarget.isBlank() ||
            decodedTarget.lowercase() in UNKNOWN_SENTINELS ||
            (handle?.scheme.equals("tel", ignoreCase = true) && decodedTarget.none { it.isDigit() })

        val isUnknownOrPrivate = isBlockedByPresentation || isSentinel
        val safeDisplayNumber = if (isUnknownOrPrivate) "" else decodedTarget
        val safeNormalized = if (isUnknownOrPrivate) "" else canonicalComparisonDigits(decodedTarget)

        return ParsedCallDescriptor(
            direction = direction,
            rawHandleUri = rawUriString,
            displayNumber = safeDisplayNumber,
            normalizedNumber = safeNormalized,
            presentation = presentation,
            isUnknownOrPrivate = isUnknownOrPrivate,
            creationTimeMillis = creationTimeMillis
        )
    }

    internal fun decodeHandleNumber(handle: Uri?): String {
        if (handle == null) return ""
        val scheme = handle.scheme?.lowercase().orEmpty()
        val ssp = when {
            scheme == "tel" || scheme == "sip" -> Uri.decode(handle.schemeSpecificPart.orEmpty())
            scheme.isEmpty() -> Uri.decode(handle.toString())
            else -> ""
        }
        if (ssp.isBlank()) return ""
        val withoutParams = ssp.substringBefore(';').trim()
        val cleanTarget = if (scheme == "sip") {
            withoutParams.substringBefore('@').trim()
        } else {
            withoutParams
        }
        return cleanTarget.trim()
    }

    internal fun canonicalComparisonDigits(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    fun buildAnnouncementText(
        contactName: String?,
        displayNumber: String,
        isUnknownOrPrivate: Boolean
    ): String {
        if (isUnknownOrPrivate) {
            return "MAX: Incoming call from an unknown number."
        }
        val cleanContact = contactName?.trim().orEmpty()
        if (cleanContact.isNotEmpty()) {
            return "MAX: Incoming call from $cleanContact."
        }
        val cleanNumber = displayNumber.trim()
        if (cleanNumber.isNotEmpty()) {
            return "MAX: Incoming call from $cleanNumber."
        }
        return "MAX: Incoming call from an unknown number."
    }

    /**
     * Resolves an incoming caller's contact name ONLY when READ_CONTACTS is granted.
     * Queries PhoneLookup.CONTENT_FILTER_URI first and falls back to strict normalized digit
     * equality on CommonDataKinds.Phone; never returns an unrelated first row.
     */
    fun resolveContactNameForNumber(ctx: Context, callerNumber: String): String? {
        val trimmed = callerNumber.trim()
        if (trimmed.isEmpty()) return null
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val targetCanonical = canonicalComparisonDigits(trimmed)
        if (targetCanonical.length < 3) return null

        // Primary official lookup: ContactsContract.PhoneLookup.CONTENT_FILTER_URI
        try {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(trimmed)
            )
            val projection = arrayOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.NUMBER
            )
            ctx.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.NUMBER)
                while (cursor.moveToNext()) {
                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    if (displayName.isBlank()) continue
                    val returnedNumber = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    if (returnedNumber.isBlank()) {
                        return displayName
                    }
                    val returnedCanonical = canonicalComparisonDigits(returnedNumber)
                    if (numbersMatchStrictly(targetCanonical, returnedCanonical, trimmed, returnedNumber)) {
                        return displayName
                    }
                }
            }
        } catch (_: Exception) {
        }

        // Strict normalized fallback across Phone.CONTENT_URI for providers that don't handle PhoneLookup
        try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER
            )
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val normIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER)
                var count = 0
                while (cursor.moveToNext() && count < 10_000) {
                    count++
                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    if (displayName.isBlank()) continue
                    val rawNum = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    val normNum = if (normIdx >= 0) cursor.getString(normIdx)?.trim().orEmpty() else ""
                    val candidateNum = rawNum.ifBlank { normNum }
                    if (candidateNum.isBlank()) continue
                    val candidateCanonical = canonicalComparisonDigits(candidateNum)
                    if (numbersMatchStrictly(targetCanonical, candidateCanonical, trimmed, candidateNum)) {
                        return displayName
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun numbersMatchStrictly(
        targetCanonical: String,
        candidateCanonical: String,
        targetRaw: String,
        candidateRaw: String
    ): Boolean {
        if (targetCanonical.isEmpty() || candidateCanonical.isEmpty()) return false
        if (targetCanonical.length >= 7 && candidateCanonical.length >= 7) {
            return targetCanonical == candidateCanonical
        }
        val targetDigits = targetRaw.filter { it.isDigit() }
        val candidateDigits = candidateRaw.filter { it.isDigit() }
        return targetDigits.isNotEmpty() && targetDigits == candidateDigits
    }
}

/**
 * Helper for requesting and inspecting Android 10+ (API 29+) ROLE_CALL_SCREENING.
 * Uses ROLE_CALL_SCREENING instead of ROLE_DIALER so MAX reads Call.Details accurately
 * without replacing the system Phone app or requesting restricted READ_CALL_LOG.
 */
object CallRoleHelper {

    fun isCallScreeningSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.Q

    fun isCallScreeningRoleHeld(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val rm = ctx.getSystemService(RoleManager::class.java) ?: return false
            rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        } catch (_: Exception) {
            false
        }
    }

    fun isCallScreeningRoleAvailable(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val rm = ctx.getSystemService(RoleManager::class.java) ?: return false
            rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)
        } catch (_: Exception) {
            false
        }
    }

    fun createRequestCallScreeningRoleIntent(ctx: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val rm = ctx.getSystemService(RoleManager::class.java) ?: return null
            if (!rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return null
            rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
        } catch (_: Exception) {
            null
        }
    }
}
