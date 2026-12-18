package io.homeassistant.companion.android.hatail

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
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
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import es.tecnogesfausti.hatail.core.TailnetAddressPolicy
import io.homeassistant.companion.android.common.data.servers.ServerManager
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal data class St904Target(val ip: String, val port: Int, val revision: String) {
    val command get() = "8040000 $ip $port"
}

internal fun st904Target(ip: String, port: String, revision: String): St904Target {
    val parts = ip.split('.')
    require(parts.size == 4 && parts.all { it.matches(Regex("0|[1-9][0-9]{0,2}")) && it.toInt() in 0..255 })
    val a = parts.map(String::toInt)
    require(a[0] in 1..223 && a[0] !in setOf(10, 127))
    require(!(a[0] == 172 && a[1] in 16..31) && !(a[0] == 192 && a[1] == 168))
    require(!(a[0] == 169 && a[1] == 254) && !(a[0] == 100 && a[1] in 64..127))
    val numericPort = port.toBigDecimal().intValueExact()
    require(numericPort in 1..65535)
    require(revision.isNotBlank() && revision.length <= 128 && revision !in setOf("unknown", "unavailable"))
    return St904Target(ip, numericPort, revision)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface St904Dependencies {
    fun st904Coordinator(): HatailSt904Coordinator
    fun manualCoordinator(): HatailManualCoordinator
}

/** Only Casa's authenticated registration may request this narrowly scoped operation. */
class HatailSt904Coordinator @Inject internal constructor(
    private val servers: ServerManager,
    private val vpn: TraccarVpn,
    private val preferences: TraccarPreferences,
) {
    suspend fun run() = withContext(Dispatchers.IO) {
        val prefs = App.get().getEncryptedPrefs()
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
        try {
            fun request(path: String, body: JSONObject? = null): String {
                val builder = Request.Builder().url(server.connection.externalUrl.trimEnd('/') + path)
                    .header("Authorization", "Bearer ${requireNotNull(server.session.accessToken)}")
                if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
                client.newCall(builder.build()).execute().use {
                    if (!it.isSuccessful) throw IOException("Home Assistant HTTP ${it.code}")
                    return it.body.string()
                }
            }
            fun entity(id: String) = JSONObject(request("/api/states/$id")).getString("state")
            fun target() = st904Target(
                entity("input_text.st904_target_ip"), entity("input_number.st904_target_port"),
                entity("input_text.st904_target_revision"),
            )
            val enabled = entity("input_boolean.st904_hatail_sync_activa") == "on"
            val first = target()
            delay(1_000)
            require(first == target())
            var status = "disabled"
            if (enabled && prefs.getBoolean("hatail.st904.auto", false)) {
                require(entity("input_boolean.st904_hatail_sync_activa") == "on")
                val tracker = prefs.getString("hatail.sms.tracker", "").orEmpty()
                val id = UUID.nameUUIDFromBytes("$serverId|${first.revision}|$tracker".toByteArray()).toString()
                val database = SmsDatabase.open(App.get())
                try {
                    val order = JSONObject().put("id", id).put("phoneNumbers", JSONArray().put(tracker))
                        .put("textMessage", JSONObject().put("text", first.command))
                    status = when (SmsDispatch(App.get(), database.sms()).dispatch(order, tracker)) {
                        SmsDispatchResult.Sent -> "dispatched"
                        SmsDispatchResult.AlreadyClaimed -> database.sms().claimFor(id)?.state ?: "uncertain"
                        SmsDispatchResult.RetryLater -> throw IOException("SMS permission or SIM unavailable")
                        is SmsDispatchResult.Unsupported -> "unsupported"
                    }
                } finally {
                    database.close()
                }
            }
            check(prefs.edit().putString("hatail.st904.last_status", status)
                .putString("hatail.st904.last_revision", first.revision).commit())
            request("/api/events/hatail_st904_sync", JSONObject().put("status", status)
                .put("revision", first.revision).put("server_id", serverId).put("source", "HATailAPK"))
        } finally {
            client.connectionPool.evictAll()
        }
    }
}

class HatailSt904Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        EntryPointAccessors.fromApplication(applicationContext, St904Dependencies::class.java).st904Coordinator().run()
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val manager = WorkManager.getInstance(context)
            manager.enqueueUniqueWork("hatail-st904-now", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<HatailSt904Worker>().setConstraints(constraints)
                    .setInitialDelay(5, TimeUnit.SECONDS).build())
            manager.enqueueUniquePeriodicWork("hatail-st904-recovery", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HatailSt904Worker>(15, TimeUnit.MINUTES).setConstraints(constraints).build())
        }
    }
}

/** Reject notifications without a webhook ID, from another HA, or from notification replies. */
suspend fun handleSt904Notification(context: Context, servers: ServerManager, data: Map<String, String>, source: String): Boolean {
    if (data["message"] !in setOf("command_hatail_st904_sync", "command_hatail_st904_queue")) return false
    if (source != "Websocket") return true
    val webhook = data["webhook_id"] ?: return true
    val server = servers.getServer(webhookId = webhook) ?: return true
    val casa = App.get().getEncryptedPrefs().getInt("hatail.casa.server", -1)
    if (server.id == casa) {
        if (data["message"] == "command_hatail_st904_queue") HatailManualWorker.schedule(context)
        else HatailSt904Worker.schedule(context)
    }
    return true
}
