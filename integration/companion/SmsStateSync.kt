package io.homeassistant.companion.android.hatail

import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** Keep local results until the backend can confirm that each individual state was persisted. */
internal class SmsStateSync(private val store: SmsStoreDao, private val transport: SmsGatewayTransport) {
    suspend fun sendBatch(config: SmsGatewayConfig) {
        for (item in store.pendingStates(25)) {
            check(item.recipient.isNotBlank())
            val state = when (item.state) {
                "sent" -> "Sent"
                "failed" -> "Failed"
                else -> error("Unsupported SMS state")
            }
            val recipient = JSONObject().put("phoneNumber", item.recipient).put("state", state)
            val payload = JSONObject().put("id", item.id).put("state", state)
                .put("recipients", JSONArray().put(recipient))
                .put("states", JSONObject().put(state, Instant.ofEpochMilli(item.updatedAt).toString()))
            transport.updateStates(config, JSONArray().put(payload))
            // This backend can return 204 after a per-message error; keep the result pending.
            // The pending-message API is paginated internally, so absence there proves nothing.
        }
    }
}
