package io.homeassistant.companion.android.hatail

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.PhoneNumberUtils
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tailscale.ipn.App
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import java.time.OffsetDateTime

internal data class SmsSettingsState(
    val url: String = "",
    val device: String = "",
    val tracker: String = "",
    val hasToken: Boolean = false,
    val registering: Boolean = false,
    val message: String = "",
    val loaded: Boolean = false,
    val receiving: Boolean = false,
    val haAutomatic: Boolean = false,
    val haStatus: String = "Sin comprobar",
    val haManual: Boolean = false,
    val manualStatus: String = "Sin comprobar",
)

@HiltViewModel
internal class HatailSmsSettings @Inject constructor(
    private val preferences: TraccarPreferences,
    private val transport: SmsGatewayTransport,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val mutable = MutableStateFlow(SmsSettingsState())
    val state = mutable.asStateFlow()
    private val mutableHistory = MutableStateFlow<List<SmsHistoryRecord>>(emptyList())
    val history = mutableHistory.asStateFlow()
    private val mutableCommands = MutableStateFlow<List<SmsOutgoingClaim>>(emptyList())
    val commands = mutableCommands.asStateFlow()

    suspend fun refreshHistory() = withContext(Dispatchers.IO) {
        val database = SmsDatabase.open(context)
        try {
            mutableHistory.value = database.sms().recentHistory()
            mutableCommands.value = database.sms().recentCommands()
            val prefs = App.get().getEncryptedPrefs()
            mutable.value = mutable.value.copy(
                haAutomatic = prefs.getBoolean("hatail.st904.auto", false),
                haStatus = prefs.getString("hatail.st904.last_status", "Sin comprobar").orEmpty(),
                haManual = prefs.getBoolean("hatail.st904.manual", false),
                manualStatus = prefs.getString("hatail.st904.manual_status", "Sin comprobar").orEmpty(),
            )
        } finally {
            database.close()
        }
    }

    fun load() = viewModelScope.launch {
        if (mutable.value.registering) return@launch
        val settings = withContext(Dispatchers.IO) {
            val prefs = App.get().getEncryptedPrefs()
            SmsSettingsState(
                url = prefs.getString("hatail.sms.url", "").orEmpty(),
                device = prefs.getString("hatail.sms.device", "").orEmpty(),
                tracker = prefs.getString("hatail.sms.tracker", "").orEmpty(),
                hasToken = !prefs.getString("hatail.sms.token", "").isNullOrBlank(),
                loaded = true,
                receiving = prefs.getBoolean("hatail.sms.enabled", false),
                haAutomatic = prefs.getBoolean("hatail.st904.auto", false),
                haStatus = prefs.getString("hatail.st904.last_status", "Sin comprobar").orEmpty(),
                haManual = prefs.getBoolean("hatail.st904.manual", false),
                manualStatus = prefs.getString("hatail.st904.manual_status", "Sin comprobar").orEmpty(),
            )
        }
        if (!mutable.value.registering) mutable.value = settings
        if (settings.receiving) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, HatailSmsService::class.java))
            } catch (_: Exception) {
                mutable.value = mutable.value.copy(message = "No se pudo reanudar la recepción; detén y vuelve a activarla.")
            }
        }
    }

    /** Resume configured ST-904 functions whenever the verified connection is opened. */
    fun resumeConfigured() {
        val prefs = App.get().getEncryptedPrefs()
        val tracker = prefs.getString("hatail.sms.tracker", "").orEmpty()
        if (tracker.isBlank()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            check(prefs.edit().putBoolean("hatail.st904.manual", true).putBoolean("hatail.st904.auto", true).commit())
            HatailManualWorker.schedule(context)
            HatailSt904Worker.schedule(context)
        }
        val configured = listOf("hatail.sms.url", "hatail.sms.token", "hatail.sms.device")
            .all { !prefs.getString(it, "").isNullOrBlank() }
        if (configured && ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED) {
            check(prefs.edit().putBoolean("hatail.sms.enabled", true).putBoolean("hatail.sms.sending", false).commit())
            try {
                ContextCompat.startForegroundService(context, Intent(context, HatailSmsService::class.java))
            } catch (_: Exception) {
                mutable.value = mutable.value.copy(message = "No se pudo iniciar la sincronización de SMS; abre de nuevo HATailscale.")
            }
        }
    }

    fun register(url: String, tracker: String, username: String, password: String) = viewModelScope.launch {
        if (!mutable.value.loaded || mutable.value.registering || mutable.value.hasToken) return@launch
        mutable.value = mutable.value.copy(registering = true)
        try {
            val normalized = PhoneNumberUtils.normalizeNumber(tracker)
            require(normalized.matches(Regex("\\+?[0-9]{5,20}")))
            mutable.value = mutable.value.copy(message = "Registrando el dispositivo por Tailscale…")
            val (id, token) = transport.register(url, username.trim(), password)
            val checked = validateSmsGateway(SmsGatewayConfig(url, token), preferences.tailnet())
            withContext(Dispatchers.IO) {
                check(
                    App.get().getEncryptedPrefs().edit().putString("hatail.sms.url", checked.mobileUrl)
                        .putString("hatail.sms.device", id).putString("hatail.sms.token", token)
                        .putString("hatail.sms.tracker", normalized).putBoolean("hatail.sms.enabled", false).putBoolean("hatail.st904.auto", false).putBoolean("hatail.st904.manual", false).commit(),
                )
            }
            mutable.value = SmsSettingsState(checked.mobileUrl, id, normalized, true, false, "Dispositivo registrado y guardado.", true)
            resumeConfigured()
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(registering = false, message = "Registro no confirmado. Comprueba en el servidor antes de reintentarlo.")
        }
    }

    fun allowHaManual() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
        if (mutable.value.tracker.isBlank()) return
        check(App.get().getEncryptedPrefs().edit().putBoolean("hatail.st904.manual", true).commit())
        mutable.value = mutable.value.copy(haManual = true)
        HatailManualWorker.schedule(context)
    }

    fun disableHaManual() {
        check(App.get().getEncryptedPrefs().edit().putBoolean("hatail.st904.manual", false).commit())
        mutable.value = mutable.value.copy(haManual = false)
    }

    fun allowHaAuto() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            mutable.value = mutable.value.copy(message = "Concede el permiso SMS antes de activar la automatización.")
            return
        }
        if (mutable.value.tracker.isBlank()) return
        check(App.get().getEncryptedPrefs().edit().putBoolean("hatail.st904.auto", true).commit())
        mutable.value = mutable.value.copy(haAutomatic = true)
        HatailSt904Worker.schedule(context)
    }

    fun disableHaAuto() {
        check(App.get().getEncryptedPrefs().edit().putBoolean("hatail.st904.auto", false).commit())
        mutable.value = mutable.value.copy(haAutomatic = false)
    }

    fun recoverHistory(username: String, password: String) = viewModelScope.launch {
        try {
            val prefs = App.get().getEncryptedPrefs()
            val tracker = prefs.getString("hatail.sms.tracker", "").orEmpty()
            val config = SmsGatewayConfig(prefs.getString("hatail.sms.url", "").orEmpty(), prefs.getString("hatail.sms.token", "").orEmpty())
            val rows = transport.recoverHistory(config, tracker, username, password)
            val database = SmsDatabase.open(context)
            try {
                for (index in 0 until rows.length()) {
                    val item = rows.getJSONObject(index)
                    val sender = item.getString("sender")
                    if (PhoneNumberUtils.normalizeNumber(sender) != PhoneNumberUtils.normalizeNumber(tracker)) continue
                    database.sms().recordHistory(
                        SmsHistoryRecord(
                            item.getString("id"), sender, item.getString("contentPreview"),
                            OffsetDateTime.parse(item.getString("receivedAt")).toInstant().toEpochMilli(), true,
                        ),
                    )
                }
            } finally {
                database.close()
            }
            refreshHistory()
            mutable.value = mutable.value.copy(message = "Historial recuperado del servidor.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(message = "No se pudo recuperar el historial. Revisa la conexión y la cuenta del gateway.")
        }
    }

    fun sendCommand(command: String) = viewModelScope.launch {
        try {
            require(command.isNotBlank() && !command.contains('{') && !command.contains('}'))
            val tracker = App.get().getEncryptedPrefs().getString("hatail.sms.tracker", "").orEmpty()
            val database = SmsDatabase.open(context)
            val result = try {
                val order = JSONObject().put("id", UUID.randomUUID().toString())
                    .put("phoneNumbers", JSONArray().put(tracker))
                    .put("textMessage", JSONObject().put("text", command))
                SmsDispatch(context, database.sms()).dispatch(order, tracker)
            } finally {
                database.close()
            }
            val message = when (result) {
                SmsDispatchResult.Sent -> "Comando entregado a Android para envío. Espera la respuesta del ST-904."
                SmsDispatchResult.RetryLater -> "No se pudo enviar: revisa permiso SMS y SIM predeterminada."
                SmsDispatchResult.AlreadyClaimed -> "Envío no repetido; revisa el estado antes de reintentar."
                is SmsDispatchResult.Unsupported -> "Completa la plantilla y usa un SMS de una sola parte."
            }
            mutable.value = mutable.value.copy(message = message)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(message = "No se pudo preparar el SMS. Revisa el número y el comando.")
        }
    }

    fun startReceiving() = viewModelScope.launch {
        try {
            check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED)
            val prefs = App.get().getEncryptedPrefs()
            val config = SmsGatewayConfig(prefs.getString("hatail.sms.url", "").orEmpty(), prefs.getString("hatail.sms.token", "").orEmpty())
            val device = prefs.getString("hatail.sms.device", "").orEmpty()
            check(!prefs.getString("hatail.sms.tracker", "").isNullOrBlank())
            transport.verifyDevice(config, device)
            check(prefs.edit().putBoolean("hatail.sms.enabled", true).putBoolean("hatail.sms.sending", false).commit())
            ContextCompat.startForegroundService(context, Intent(context, HatailSmsService::class.java))
            mutable.value = mutable.value.copy(receiving = true, message = "Recepción activada. Solo se guardan SMS del ST-904 configurado.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            App.get().getEncryptedPrefs().edit().putBoolean("hatail.sms.enabled", false).commit()
            mutable.value = mutable.value.copy(receiving = false, message = "No se pudo activar. Revisa los permisos y la conexión.")
        }
    }

    fun stopReceiving() {
        App.get().getEncryptedPrefs().edit().putBoolean("hatail.sms.enabled", false).commit()
        context.stopService(Intent(context, HatailSmsService::class.java))
        mutable.value = mutable.value.copy(receiving = false, message = "Recepción detenida")
    }

    fun verify() = viewModelScope.launch {
        try {
            val (config, device) = withContext(Dispatchers.IO) {
                val prefs = App.get().getEncryptedPrefs()
                SmsGatewayConfig(
                    prefs.getString("hatail.sms.url", "").orEmpty(),
                    prefs.getString("hatail.sms.token", "").orEmpty(),
                ) to prefs.getString("hatail.sms.device", "").orEmpty()
            }
            mutable.value = mutable.value.copy(message = "Comprobando la conexión privada…")
            transport.verifyDevice(config, device)
            mutable.value = mutable.value.copy(message = "Conexión y dispositivo verificados por Tailscale.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(message = "No se pudo verificar la conexión y el dispositivo. Revisa VPN y credenciales.")
        }
    }

    fun save(url: String, device: String, tracker: String, token: String) = viewModelScope.launch {
        try {
            val normalized = PhoneNumberUtils.normalizeNumber(tracker)
            require(normalized.matches(Regex("\\+?[0-9]{5,20}")))
            require(device.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            withContext(Dispatchers.IO) {
                val prefs = App.get().getEncryptedPrefs()
                val previousDevice = prefs.getString("hatail.sms.device", "").orEmpty()
                val previousUrl = prefs.getString("hatail.sms.url", "").orEmpty()
                if (token.isBlank() && (previousDevice != device || previousUrl != url.trim().trimEnd('/'))) {
                    error("A new device or server requires its token")
                }
                val actualToken = token.ifBlank { prefs.getString("hatail.sms.token", "").orEmpty() }
                val config = validateSmsGateway(SmsGatewayConfig(url, actualToken), preferences.tailnet())
                check(
                    prefs.edit().putString("hatail.sms.url", config.mobileUrl)
                        .putString("hatail.sms.device", device)
                        .putString("hatail.sms.tracker", normalized)
                        .putString("hatail.sms.token", config.token)
                        .putBoolean("hatail.sms.enabled", false).putBoolean("hatail.st904.auto", false).putBoolean("hatail.st904.manual", false).commit(),
                )
            }
            mutable.value = SmsSettingsState(url.trim().trimEnd('/'), device, normalized, true, false, "Configuración guardada", true)
            resumeConfigured()
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(message = "Revisa URL privada, identificador, número y token; conecta primero Tailscale.")
        }
    }
}
