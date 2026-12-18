package io.homeassistant.companion.android.hatail

import android.content.Context
import android.telephony.PhoneNumberUtils
import es.tecnogesfausti.hatail.core.St904ManualCommand
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

internal data class SmsManualOutcome(val requestId: String, val smsId: String, val status: String)

/** Called only by the authenticated HA adapter after its receiving/enable checks. No network contract is assumed here. */
internal class SmsManualProcessor(private val context: Context, private val store: SmsStoreDao) {
    suspend fun receive(serverId: Int, tracker: String, order: St904ManualCommand, now: Instant): SmsManualReceipt {
        require(serverId >= 0)
        val normalizedTracker = PhoneNumberUtils.normalizeNumber(tracker)
        require(normalizedTracker.matches(Regex("\\+?[0-9]{5,20}")))
        val previous = store.manualReceipt(serverId, order.requestId)
        if (previous != null) {
            require(previous.fingerprint == order.fingerprint() && previous.tracker == normalizedTracker) {
                "request_id_reused_with_different_command_or_tracker"
            }
            return previous
        }
        order.validate(now)
        val receipt = SmsManualReceipt(
            serverId, order.requestId, order.smsId(serverId, normalizedTracker), order.fingerprint(),
            normalizedTracker, order.commandKey, now.toEpochMilli(), order.expiresAt.toEpochMilli(),
        )
        store.rememberManual(receipt)
        val remembered = requireNotNull(store.manualReceipt(serverId, order.requestId))
        require(remembered.fingerprint == receipt.fingerprint && remembered.tracker == receipt.tracker) {
            "request_id_reused_with_different_command_or_tracker"
        }
        return remembered
    }

    /** Call only after HA has accepted the 'received' acknowledgement. */
    suspend fun dispatch(serverId: Int, tracker: String, order: St904ManualCommand): SmsManualOutcome {
        val receipt = receive(serverId, tracker, order, Instant.now())
        val existing = store.claimFor(receipt.smsId)
        if (existing != null) return SmsManualOutcome(order.requestId, receipt.smsId, existing.state)
        // Expiry is rechecked for an order received earlier but not yet claimed for dispatch.
        order.validate(Instant.now())
        val message = JSONObject().put("id", receipt.smsId)
            .put("phoneNumbers", JSONArray().put(receipt.tracker))
            .put("textMessage", JSONObject().put("text", order.text))
            .put("validUntil", order.expiresAt.toString())
        val result = SmsDispatch(context, store).dispatch(message, receipt.tracker)
        val status = when (result) {
            SmsDispatchResult.Sent -> "dispatched"
            SmsDispatchResult.AlreadyClaimed -> store.claimFor(receipt.smsId)?.state ?: "uncertain"
            SmsDispatchResult.RetryLater -> "retry_pending"
            is SmsDispatchResult.Unsupported -> "rejected"
        }
        return SmsManualOutcome(order.requestId, receipt.smsId, status)
    }
}
