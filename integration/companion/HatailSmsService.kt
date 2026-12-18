package io.homeassistant.companion.android.hatail

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tailscale.ipn.App
import dagger.hilt.android.AndroidEntryPoint
import io.homeassistant.companion.android.common.R
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val SMS_SERVICE_CHANNEL = "hatail_sms_gateway"
private const val SMS_SERVICE_NOTIFICATION = 48112

/** Explicitly enabled by the user; independent of the currently displayed Home Assistant. */
@AndroidEntryPoint
class HatailSmsService : Service() {
    @Inject internal lateinit var transport: SmsGatewayTransport
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (started) return START_NOT_STICKY
        val prefs = App.get().getEncryptedPrefs()
        if (!prefs.getBoolean("hatail.sms.enabled", false) ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        val url = prefs.getString("hatail.sms.url", "").orEmpty()
        val token = prefs.getString("hatail.sms.token", "").orEmpty()
        val tracker = prefs.getString("hatail.sms.tracker", "").orEmpty()
        val deviceId = prefs.getString("hatail.sms.device", "").orEmpty()
        if (url.isBlank() || token.isBlank() || tracker.isBlank() || deviceId.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(SMS_SERVICE_CHANNEL, "Gateway SMS", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(this, SMS_SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ic_notification)
            .setContentTitle("Gateway SMS activo")
            .setContentText("Conexión privada con el servidor SMS")
            .setOngoing(true)
            .build()
        try {
            ServiceCompat.startForeground(
                this,
                SMS_SERVICE_NOTIFICATION,
                notification,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (_: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        val config = SmsGatewayConfig(url, token)
        if (!prefs.getBoolean("hatail.sms.sending", false)) {
            scope.launch {
                val database = SmsDatabase.open(applicationContext)
                try {
                    val incoming = SmsIncomingSync(database.sms(), transport)
                    while (isActive) {
                        try {
                            incoming.drain(config)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // The persistent queue remains intact until the private server accepts it.
                        }
                        delay(30_000)
                    }
                } finally {
                    database.close()
                }
            }
            return START_NOT_STICKY
        }
        scope.launch {
            val database = SmsDatabase.open(applicationContext)
            try {
                val dao = database.sms()
                val incoming = SmsIncomingSync(dao, transport)
                val dispatch = SmsDispatch(applicationContext, dao)
                for (signal in wake) {
                    try {
                        incoming.drain(config)
                        val now = System.currentTimeMillis()
                        for (order in dao.dueRejections(now - 60_000, 25)) {
                            val reason = order.reason
                            val code = when {
                                reason.contains("recipient") -> "recipient_mismatch"
                                reason.contains("expired") -> "expired"
                                reason.contains("permission") || reason.contains("Android") -> "permission_missing"
                                else -> "unsupported_format"
                            }
                            try {
                                dao.markRejectAttempt(order.id, now)
                                transport.reject(config, order.id, code)
                                dao.acknowledgeRejected(order.id)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // Keep the local quarantine and retry after the cooldown.
                            }
                        }
                        val pending = transport.pending(config)
                        for (index in 0 until pending.length()) {
                            val message = pending.optJSONObject(index) ?: continue
                            val id = message.optString("id")
                            if (id.isNotBlank() && dao.unsupported(id) != null) continue
                            when (val result = dispatch.dispatch(message, tracker)) {
                                SmsDispatchResult.Sent,
                                SmsDispatchResult.AlreadyClaimed,
                                SmsDispatchResult.RetryLater -> Unit
                                is SmsDispatchResult.Unsupported -> if (id.matches(Regex("[A-Za-z0-9_-]{1,36}"))) {
                                    dao.quarantine(SmsUnsupportedOrder(id, result.reason, System.currentTimeMillis()))
                                }
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Retain queue records. The next SSE reconnect triggers another pass.
                    }
                }
            } finally {
                database.close()
            }
        }
        scope.launch {
            while (isActive) {
                try {
                    transport.selectSse(config, deviceId)
                    transport.listen(config, onReady = { wake.trySend(Unit) }, onEvent = { wake.trySend(Unit) })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    delay(10_000)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        App.get().getEncryptedPrefs().edit().putBoolean("hatail.sms.enabled", false).commit()
        stopSelf()
    }

    override fun onDestroy() {
        wake.close()
        scope.cancel()
        super.onDestroy()
    }
}
