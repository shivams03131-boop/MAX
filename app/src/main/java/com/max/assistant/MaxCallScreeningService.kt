package com.max.assistant

import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log

/**
 * Android 10–15+ CallScreeningService for MAX incoming call identification.
 *
 * - Retrieves caller handle URI, handlePresentation, and callDirection from Telecom Call.Details.
 * - Never blocks, rejects, silences, or alters call logs/notifications (passes CallResponse cleanly).
 * - Never requests restricted READ_CALL_LOG or replaces the system Phone/Dialer role.
 * - Resolves contact names via ContactsContract.PhoneLookup only when READ_CONTACTS is granted,
 *   and triggers MAX's voice announcement cleanly via MaxController.
 */
class MaxCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val response = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSilenceCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        try {
            respondToCall(callDetails, response)
        } catch (e: Exception) {
            Log.w(TAG, "respondToCall failed: ${e.message}")
        }

        val outcome = CallSessionManager.processTelecomCallDetails(applicationContext, callDetails)
        when (outcome) {
            is CallSessionManager.ScreenCallOutcome.IncomingAccepted -> {
                val announcementsEnabled = MaxPreferenceStore(applicationContext)
                    .loadPersonalization()
                    .incomingCallAnnouncementsEnabled
                if (announcementsEnabled) {
                    MaxController.onIncomingCallSession(applicationContext, outcome.session)
                } else {
                    MaxController.syncIncomingCallStateOnly(outcome.session)
                }
            }
            is CallSessionManager.ScreenCallOutcome.DuplicateIgnored -> {
                Log.d(TAG, "Ignored duplicate Telecom screening callback for session ${outcome.activeSessionId}")
            }
            is CallSessionManager.ScreenCallOutcome.OutgoingObserved -> {
                Log.d(TAG, "Observed outgoing call direction; skipping incoming announcement.")
            }
        }
    }

    companion object {
        private const val TAG = "MaxCallScreeningService"
    }
}
