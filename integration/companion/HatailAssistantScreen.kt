@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.homeassistant.companion.android.hatail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.lifecycle.ViewModel
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import io.homeassistant.companion.android.common.compose.composable.HAModalBottomSheet
import io.homeassistant.companion.android.common.compose.composable.rememberHAModalBottomSheetState
import io.homeassistant.companion.android.common.compose.theme.HADimens
import io.homeassistant.companion.android.common.data.servers.ServerManager
import java.io.IOException
import java.security.KeyStore
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import android.util.Base64

private class AssistantKeyStore(context: Context) {
    private val preferences = context.getSharedPreferences("hatail.assistant", Context.MODE_PRIVATE)
    private val alias = "hatail.openrouter.key"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    fun load(): String = runCatching {
        val iv = Base64.decode(preferences.getString("iv", ""), Base64.NO_WRAP)
        val data = Base64.decode(preferences.getString("value", ""), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    }.getOrDefault("")

    fun save(value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        check(
            preferences.edit()
                .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString("value", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .commit(),
        ) { "No se pudo guardar la clave." }
    }

    fun clear() { preferences.edit().remove("iv").remove("value").apply() }
}

internal class HatailAssistantClient @Inject constructor(private val servers: ServerManager) {
    private val http = OkHttpClient()

    suspend fun ask(home: Home, serverId: Int, entityId: String, question: String, key: String, model: String): String {
        require(entityId.matches(Regex("sensor\\.[a-z0-9_]+"))) { "Indica una entidad sensor.* válida." }
        require(question.isNotBlank() && key.isNotBlank() && model.isNotBlank()) { "Completa la pregunta, el modelo y la clave." }
        check(HatailAccess.allowed) { "La VPN no está verificada." }
        val server = servers.servers().singleOrNull { it.id == serverId && it.connection.isRegistered }
            ?: error("La sesión de Companion no está disponible.")
        check(servers.getServer()?.id == serverId) { "Ha cambiado el servidor activo. Repite la consulta." }
        val entity = servers.integrationRepository(server.id).getEntity(entityId)
            ?: error("El sensor no existe o no está disponible.")
        check(HatailAccess.allowed && servers.getServer()?.id == serverId) {
            "La conexión cambió durante la consulta."
        }
        val unit = entity.attributes["unit_of_measurement"]?.toString().orEmpty()
        val readAt = DateFormat.getDateTimeInstance().format(Date())
        val prompt = buildString {
            append("Vivienda: ${home.name}. Sensor: $entityId. Valor: ${entity.state} $unit. ")
            append("Leído: $readAt. Pregunta: $question. Responde en español, sin inventar datos.")
        }
        val payload = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val response = withContext(Dispatchers.IO) {
            val request = Request.Builder().url("https://openrouter.ai/api/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
            http.newCall(request).execute().use { result ->
                if (!result.isSuccessful) throw IOException("OpenRouter devolvió HTTP ${result.code}.")
                JSONObject(result.body?.string().orEmpty()).getJSONArray("choices")
                    .getJSONObject(0).getJSONObject("message").optString("content")
            }
        }
        return "$response\n\nOrigen: ${home.name} · $entityId · $readAt"
    }
}

@HiltViewModel
internal class HatailAssistantViewModel @Inject constructor(val client: HatailAssistantClient) : ViewModel()

@Composable
internal fun HatailAssistantSheet(home: Home, serverId: Int?, onDismiss: () -> Unit) {
    val client = hiltViewModel<HatailAssistantViewModel>().client
    val context = LocalContext.current
    val keyStore = remember(context) { AssistantKeyStore(context.applicationContext) }
    var key by remember { mutableStateOf(keyStore.load()) }
    var model by remember { mutableStateOf("openrouter/free") }
    var entity by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    HAModalBottomSheet(bottomSheetState = rememberHAModalBottomSheetState(skipPartiallyExpanded = true), onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(HADimens.SPACE4)) {
            Text("Asistente IA · ${home.name}")
            Text("La pregunta y el valor del sensor se enviarán a OpenRouter. La clave se cifra en el teléfono.")
            OutlinedTextField(key, { key = it }, label = { Text("Clave OpenRouter") }, visualTransformation = PasswordVisualTransformation())
            Button(onClick = {
                try { keyStore.save(key.trim()); answer = "Clave guardada en el teléfono." }
                catch (failure: Exception) { answer = failure.message ?: "No se pudo guardar la clave." }
            }) { Text("Guardar clave") }
            Button(onClick = { keyStore.clear(); key = ""; answer = "Clave borrada." }) { Text("Borrar clave") }
            OutlinedTextField(model, { model = it }, label = { Text("Modelo") })
            OutlinedTextField(entity, { entity = it }, label = { Text("Entidad sensor.*") })
            OutlinedTextField(question, { question = it }, label = { Text("Pregunta") })
            Button(enabled = !busy && serverId != null, onClick = {
                val target = serverId ?: return@Button
                busy = true
                answer = "Consultando…"
                scope.launch {
                    try {
                        answer = client.ask(home, target, entity.trim(), question.trim(), key.trim(), model.trim())
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        answer = failure.message ?: "No se pudo completar la consulta."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Consultar") }
            if (serverId == null) Text("Espera a que se conecte Home Assistant.")
            if (answer.isNotBlank()) Text(answer)
        }
    }
}
