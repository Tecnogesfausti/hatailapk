package io.homeassistant.companion.android.hatail

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class HatailSmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "es.tecnogesfausti.hatailapk.SMS_SENT") return
        val id = intent.data?.lastPathSegment ?: return
        val result = resultCode
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val database = SmsDatabase.open(context)
                try {
                    database.sms().setState(id, if (result == Activity.RESULT_OK) "sent" else "failed", System.currentTimeMillis())
                    HatailManualWorker.schedule(context)
                    if (com.tailscale.ipn.App.get().getEncryptedPrefs().getBoolean("hatail.st904.auto", false)) {
                        HatailSt904Worker.schedule(context)
                    }
                } finally {
                    database.close()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
