package io.homeassistant.companion.android.hatail

import es.tecnogesfausti.hatail.core.TailnetAddressPolicy
import java.io.IOException
import android.net.Uri
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Gateway credentials and destination are supplied by the encrypted configuration, never logged. */
internal data class SmsGatewayConfig(val mobileUrl: String, val token: String)

internal fun validateSmsGateway(config: SmsGatewayConfig, tailnet: String): SmsGatewayConfig {
    val uri = URI(config.mobileUrl.trim()).normalize()
    require(TailnetAddressPolicy.accepts(uri, tailnet))
    require(uri.rawPath.trimEnd('/') == "/api/mobile/v1")
    require(config.token.isNotBlank() && config.token.none { it == '\r' || it == '\n' })
    return config.copy(mobileUrl = uri.toString().trimEnd('/'))
}

/** Every request gets a verified VPN socket factory and DNS, with redirects disabled. */
internal fun verifySmsDeviceResponse(body: String, deviceId: String) {
    if (JSONObject(body).optJSONObject("device")?.optString("id") != deviceId) {
        throw IOException("Gateway device identity does not match")
    }
}

internal fun parseSmsRegistration(body: String): Pair<String, String> {
    val response = JSONObject(body)
    if (response.isNull("id") || response.isNull("token")) throw IOException("Gateway registration response incomplete")
    val id = response.optString("id")
    val token = response.optString("token")
    if (id.isBlank() || token.isBlank()) throw IOException("Gateway registration response incomplete")
    return id to token
}

internal class SmsGatewayTransport @Inject constructor(
    private val vpn: TraccarVpn,
    private val preferences: TraccarPreferences,
) {
    private val base = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .followSslRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
    private val json = "application/json; charset=utf-8".toMediaType()

    /** A bounded SSE session; caller reconnects and pulls the queue after every session starts. */
    suspend fun listen(config: SmsGatewayConfig, onReady: () -> Unit, onEvent: () -> Unit) = withContext(Dispatchers.IO) {
        val checked = validateSmsGateway(config, preferences.tailnet())
        val network = vpn.network()
        val client = base.newBuilder().socketFactory(network.socketFactory)
            .dns { network.getAllByName(it).toList() }
            .callTimeout(60, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        try {
            val request = Request.Builder().url("${checked.mobileUrl}/events")
                .header("Authorization", "Bearer ${checked.token}")
                .header("Accept", "text/event-stream").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful || response.header("Content-Type")?.startsWith("text/event-stream") != true) {
                    throw IOException("Gateway event stream unavailable")
                }
                onReady()
                val source = response.body.source()
                var hasEvent = false
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8LineStrict(16_384)
                    if (line.isEmpty()) {
                        if (hasEvent) onEvent()
                        hasEvent = false
                    } else if (line.startsWith("data:") || line.startsWith("event:")) {
                        hasEvent = true
                    }
                }
            }
        } finally {
            client.connectionPool.evictAll()
        }
    }

    suspend fun register(url: String, username: String, password: String): Pair<String, String> = withContext(Dispatchers.IO) {
        require(username.isNotBlank() && password.isNotBlank() && !username.contains(':'))
        val payload = JSONObject().put("name", "HATailAPK").put("pushToken", JSONObject.NULL)
        parseSmsRegistration(
            execute(SmsGatewayConfig(url, "registration"), "device") {
                it.header("Authorization", Credentials.basic(username, password))
                    .post(payload.toString().toRequestBody(json))
            },
        )
    }

    suspend fun recoverHistory(
        config: SmsGatewayConfig,
        tracker: String,
        username: String,
        password: String,
    ): JSONArray = withContext(Dispatchers.IO) {
        require(username.isNotBlank() && password.isNotBlank() && !username.contains(':'))
        val path = "../../3rdparty/v1/incoming?sender=${Uri.encode(tracker)}&limit=100"
        JSONArray(execute(config, path) { it.header("Authorization", Credentials.basic(username, password)).get() })
    }

    suspend fun verifyDevice(config: SmsGatewayConfig, deviceId: String) = withContext(Dispatchers.IO) {
        require(deviceId.isNotBlank())
        verifySmsDeviceResponse(execute(config, "device") { it.get() }, deviceId)
    }

    suspend fun selectSse(config: SmsGatewayConfig, deviceId: String) = withContext(Dispatchers.IO) {
        require(deviceId.isNotBlank())
        val payload = JSONObject().put("id", deviceId).put("pushToken", JSONObject.NULL)
        execute(config, "device") { it.patch(payload.toString().toRequestBody(json)) }
        Unit
    }

    /** Backend contract requested from the add-on maintainer: id-scoped, authenticated, idempotent rejection. */
    suspend fun reject(config: SmsGatewayConfig, id: String, reason: String) = withContext(Dispatchers.IO) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,36}")))
        require(reason in setOf("unsupported_format", "recipient_mismatch", "expired", "permission_missing"))
        val body = JSONObject().put("reason", reason).toString().toRequestBody(json)
        execute(config, "message/${Uri.encode(id)}/reject") { it.post(body) }
        Unit
    }

    suspend fun pending(config: SmsGatewayConfig): JSONArray = withContext(Dispatchers.IO) {
        JSONArray(execute(config, "message?order=fifo") { it.get() })
    }

    suspend fun updateStates(config: SmsGatewayConfig, states: JSONArray) = withContext(Dispatchers.IO) {
        execute(config, "message") { it.patch(states.toString().toRequestBody(json)) }
        Unit
    }

    suspend fun uploadIncoming(config: SmsGatewayConfig, item: SmsIncomingRecord) = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("id", item.id).put("type", "SMS").put("sender", item.sender)
            .put("contentPreview", item.body).put("receivedAtMs", item.receivedAt)
        execute(config, "incoming") { it.post(payload.toString().toRequestBody(json)) }
        Unit
    }

    private suspend fun execute(
        config: SmsGatewayConfig,
        path: String,
        method: (Request.Builder) -> Request.Builder,
    ): String {
        val checked = validateSmsGateway(config, preferences.tailnet())
        val network = vpn.network()
        val client = base.newBuilder().socketFactory(network.socketFactory)
            .dns { network.getAllByName(it).toList() }.build()
        try {
            val builder = Request.Builder().url("${checked.mobileUrl}/$path")
                .header("Authorization", "Bearer ${checked.token}")
            client.newCall(method(builder).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Gateway HTTP ${response.code}")
                return response.body.string()
            }
        } finally {
            client.connectionPool.evictAll()
        }
    }
}
