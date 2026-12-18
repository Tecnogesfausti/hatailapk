package io.homeassistant.companion.android.hatail

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tailscale.ipn.App
import dagger.hilt.android.EntryPointAccessors
import es.tecnogesfausti.hatail.core.St904ManualCommand
import es.tecnogesfausti.hatail.core.TailnetAddressPolicy
import io.homeassistant.companion.android.common.data.servers.ServerManager
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private val manualClientLock = Any()

internal fun parseManualOrder(item: JSONObject): St904ManualCommand = St904ManualCommand(
    item.getString("id"),
    item.getString("command"),
    item.getString("sms"),
    Instant.parse(item.getString("created_at")),
    Instant.parse(item.getString("expires_at")),
    item.optBoolean("sensitive_confirmed", false),
)

internal fun verifyManualAck(body: String, id: String, state: String, clientId: String) {
    val response = JSONObject(body)
    require(
        response.getString("id") == id &&
            response.getString("state") == state &&
            response.getString("client_id") == clientId,
    ) { "ack_not_confirmed" }
}

/** Only the agreed HA endpoints on Casa are used; the notification never supplies a URL or SMS text. */
class HatailManualCoordinator @Inject internal constructor(
    private val servers: ServerManager,
    private val vpn: TraccarVpn,
    private val preferences: TraccarPreferences,
) {
    suspend fun run() = withContext(Dispatchers.IO) {
        val prefs = App.get().getEncryptedPrefs()
        val clientId = synchronized(manualClientLock) {
            prefs.getString("hatail.st904.client_id", null) ?: UUID.randomUUID().toString().also {
                check(prefs.edit().putString("hatail.st904.client_id", it).commit())
            }
        }
        val serverId = prefs.getInt("hatail.casa.server", -1)
        require(serverId >= 0)
        val server = requireNotNull(servers.getServer(serverId))
        val url = URI(server.connection.externalUrl)
        require(server.connection.isRegistered && !server.session.isExpired())
        require(TailnetAddressPolicy.accepts(url, preferences.tailnet()))
        require(sameHomeAssistantEndpoint(url, URI(prefs.getString("hatail.casa.server_url", "").orEmpty())))
        val network = vpn.network()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .socketFactory(network.socketFactory).dns { network.getAllByName(it).toList() }
            .callTimeout(15, TimeUnit.SECONDS).build()
        val database = SmsDatabase.open(App.get())
        try {
            fun request(path: String, body: JSONObject? = null): String {
                val builder = Request.Builder().url(server.connection.externalUrl.trimEnd('/') + path)
                    .header("Authorization", "Bearer ${requireNotNull(server.session.accessToken)}")
                if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
                client.newCall(builder.build()).execute().use {
                    if (!it.isSuccessful) throw IOException("HA queue HTTP ${it.code}")
                    return it.body.string()
                }
            }
            fun acknowledge(id: String, state: String, reason: String? = null) {
                require(id.matches(Regex("[A-Za-z0-9_.:-]{1,128}")))
                val body = JSONObject().put("state", state).put("client_id", clientId)
                reason?.let { body.put("reason", it) }
                verifyManualAck(request("/api/st904/commands/$id/ack", body), id, state, clientId)
            }
            val dao = database.sms()
            // Report durable Android results even when HA no longer lists the order as active.
            for (receipt in dao.manualReceipts(serverId)) {
                val claim = dao.claimFor(receipt.smsId) ?: continue
                val state = when (claim.state) {
                    "sent" -> "sent"
                    "failed" -> "failed"
                    else -> "uncertain"
                }
                if (receipt.reportedState != state) {
                    acknowledge(receipt.requestId, state)
                    dao.manualAcknowledged(serverId, receipt.requestId, state)
                }
            }
            val queue = JSONObject(request("/api/st904/commands?state=active&client_id=$clientId"))
            val commands = queue.getJSONArray("commands")
            require(commands.length() <= 100) { "queue_batch_too_large" }
            val enabled = queue.optBoolean("enabled", false) && prefs.getBoolean("hatail.st904.manual", false)
            if (!enabled) {
                check(
                    prefs.edit().putString("hatail.st904.manual_status", "Cola consultada; envío desactivado").commit(),
                )
                return@withContext
            }
            val tracker = prefs.getString("hatail.sms.tracker", "").orEmpty()
            val processor = SmsManualProcessor(App.get(), dao)
            for (index in 0 until commands.length()) {
                if (!prefs.getBoolean("hatail.st904.manual", false)) break
                val item = commands.getJSONObject(index)
                val id = item.optString("id")
                require(id.matches(Regex("[A-Za-z0-9_.:-]{1,128}")))
                val remoteState = item.getString("state")
                if (remoteState !in setOf("pending", "received", "dispatched", "uncertain")) continue
                if (remoteState != "pending" && item.optString("client_id") != clientId) continue
                if (remoteState in setOf("dispatched", "uncertain")) {
                    val local = dao.manualReceipt(serverId, id)
                    if (local == null || dao.claimFor(local.smsId) == null) continue
                }
                val order: St904ManualCommand
                try {
                    order = parseManualOrder(item)
                    require(
                        android.telephony.PhoneNumberUtils.normalizeNumber(item.getString("recipient")) ==
                            android.telephony.PhoneNumberUtils.normalizeNumber(tracker),
                    ) { "recipient_mismatch" }
                    processor.receive(serverId, tracker, order, Instant.now())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (error !is IllegalArgumentException &&
                        error !is org.json.JSONException &&
                        error !is java.time.DateTimeException
                    ) throw error
                    acknowledge(id, "rejected", "invalid_expired_or_unconfirmed_command")
                    continue
                }
                val receipt = requireNotNull(dao.manualReceipt(serverId, id))
                if (dao.claimFor(receipt.smsId) == null) {
                    acknowledge(id, "received")
                    dao.manualAcknowledged(serverId, id, "received")
                }
                val outcome = try {
                    processor.dispatch(serverId, tracker, order)
                } catch (_: IllegalArgumentException) {
                    acknowledge(id, "rejected", "expired_before_dispatch")
                    dao.manualAcknowledged(serverId, id, "rejected")
                    continue
                }
                val status = when (outcome.status) {
                    "claimed", "uncertain" -> "uncertain"
                    "retry_pending" -> continue
                    else -> outcome.status
                }
                acknowledge(id, status)
                dao.manualAcknowledged(serverId, id, status)
            }
            check(prefs.edit().putString("hatail.st904.manual_status", "Cola manual sincronizada").commit())
        } finally {
            database.close()
            client.connectionPool.evictAll()
        }
    }
}

class HatailManualWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        EntryPointAccessors.fromApplication(applicationContext, St904Dependencies::class.java).manualCoordinator().run()
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        App.get().getEncryptedPrefs().edit().putString(
            "hatail.st904.manual_status",
            "Esperando cola HA; reintento pendiente",
        ).commit()
        Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val manager = WorkManager.getInstance(context)
            manager.enqueueUniqueWork(
                "hatail-manual-now",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<HatailManualWorker>().setConstraints(constraints).build(),
            )
            manager.enqueueUniquePeriodicWork(
                "hatail-manual-recovery",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HatailManualWorker>(
                    15,
                    TimeUnit.MINUTES,
                ).setConstraints(constraints).build(),
            )
        }
    }
}
