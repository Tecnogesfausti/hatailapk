package io.homeassistant.companion.android.hatail

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import java.time.Instant
import java.util.UUID
import org.json.JSONObject

internal sealed interface SmsDispatchResult {
    data object Sent : SmsDispatchResult
    data object AlreadyClaimed : SmsDispatchResult
    data object RetryLater : SmsDispatchResult
    data class Unsupported(val reason: String) : SmsDispatchResult
}

/** Fail closed on unsupported formats and never dispatch a previously claimed server ID again. */
internal class SmsDispatch(private val context: Context, private val store: SmsStoreDao) {
    suspend fun dispatch(message: JSONObject, tracker: String): SmsDispatchResult {
        val id = message.optString("id")
        val recipients = message.optJSONArray("phoneNumbers") ?: return SmsDispatchResult.Unsupported("missing recipient list")
        if (id.isBlank() || id.length > 36 || recipients.length() != 1 || tracker.isBlank()) return SmsDispatchResult.Unsupported("unsupported_format")
        val destination = recipients.optString(0)
        val normalizedTracker = PhoneNumberUtils.normalizeNumber(tracker)
        if (normalizedTracker.isBlank() || PhoneNumberUtils.normalizeNumber(destination) != normalizedTracker) return SmsDispatchResult.Unsupported("recipient_mismatch")
        if (message.optBoolean("isEncrypted") || !message.isNull("dataMessage")) return SmsDispatchResult.Unsupported("invalid or unsupported order")
        if (!message.isNull("validUntil")) {
            val expiry = runCatching { Instant.parse(message.getString("validUntil")) }.getOrNull() ?: return SmsDispatchResult.Unsupported("invalid or unsupported order")
            if (!expiry.isAfter(Instant.now())) return SmsDispatchResult.Unsupported("expired")
        }
        if (!message.isNull("simNumber")) return SmsDispatchResult.Unsupported("invalid or unsupported order")
        val text = message.optJSONObject("textMessage")?.optString("text").orEmpty()
        if (text.isBlank()) return SmsDispatchResult.Unsupported("invalid or unsupported order")
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return SmsDispatchResult.RetryLater
        }
        val sms = context.getSystemService(SmsManager::class.java) ?: return SmsDispatchResult.RetryLater
        if (sms.divideMessage(text).size != 1) return SmsDispatchResult.Unsupported("invalid or unsupported order")
        if (store.claim(SmsOutgoingClaim(id, System.currentTimeMillis(), destination, commandText = text)) == -1L) return SmsDispatchResult.AlreadyClaimed
        // Claim before calling Android: after a crash the outcome is uncertain and must not be re-sent automatically.
        val result = Intent(context, HatailSmsSentReceiver::class.java)
            .setAction("es.tecnogesfausti.hatailapk.SMS_SENT")
            .setData(Uri.parse("hatail-sms://sent/${Uri.encode(id)}?nonce=${UUID.randomUUID()}"))
        val pending = PendingIntent.getBroadcast(context, 0, result, PendingIntent.FLAG_IMMUTABLE)
        try {
            sms.sendTextMessage(destination, null, text, pending, null)
        } catch (_: Exception) {
            store.setState(id, "failed", System.currentTimeMillis())
            return SmsDispatchResult.AlreadyClaimed
        }
        return SmsDispatchResult.Sent
    }
}
