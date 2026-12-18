package io.homeassistant.companion.android.hatail

/** Delete only after the server accepts the record; retries reuse its original identifier. */
internal class SmsIncomingSync(private val store: SmsStoreDao, private val transport: SmsGatewayTransport) {
    suspend fun drain(config: SmsGatewayConfig) {
        while (true) {
            val batch = store.pendingIncoming(25)
            if (batch.isEmpty()) return
            for (item in batch) {
                transport.uploadIncoming(config, item)
                store.uploadAccepted(item.id)
            }
        }
    }
}
