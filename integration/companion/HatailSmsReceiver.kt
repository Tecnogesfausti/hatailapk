package io.homeassistant.companion.android.hatail

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import com.tailscale.ipn.App
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Only the configured tracker is captured; leave disabled until onboarding explicitly enables it. */
class HatailSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = App.get().getEncryptedPrefs()
                if (!prefs.getBoolean("hatail.sms.enabled", false)) return@launch
                val tracker = prefs.getString("hatail.sms.tracker", "").orEmpty()
                if (tracker.isBlank()) return@launch
                val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
                val first = parts.firstOrNull() ?: return@launch
                val sender = first.originatingAddress ?: return@launch
                val normalizedTracker = PhoneNumberUtils.normalizeNumber(tracker)
                if (normalizedTracker.isBlank() || PhoneNumberUtils.normalizeNumber(sender) != normalizedTracker) return@launch
                if (parts.any { it.originatingAddress != sender }) return@launch
                val body = parts.joinToString("") { it.messageBody.orEmpty() }
                if (body.isBlank()) return@launch
                val pdus = intent.extras?.get("pdus") as? Array<*> ?: return@launch
                val hash = MessageDigest.getInstance("SHA-256")
                pdus.forEach { hash.update(it as? ByteArray ?: return@launch) }
                val id = hash.digest().joinToString("") { "%02x".format(it) }
                val database = SmsDatabase.open(context)
                try {
                    database.sms().capture(SmsIncomingRecord(id, sender, body, first.timestampMillis))
                } finally {
                    database.close()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
