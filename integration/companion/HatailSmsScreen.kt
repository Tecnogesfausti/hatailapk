@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.homeassistant.companion.android.hatail

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.homeassistant.companion.android.common.compose.composable.HAAccentButton
import io.homeassistant.companion.android.common.compose.composable.HAModalBottomSheet
import io.homeassistant.companion.android.common.compose.composable.HAPlainButton
import io.homeassistant.companion.android.common.compose.composable.consumeSheetScrollFling
import io.homeassistant.companion.android.common.compose.composable.rememberHAModalBottomSheetState
import io.homeassistant.companion.android.common.compose.theme.HADimens
import io.homeassistant.companion.android.common.compose.theme.HATextStyle

@Composable
internal fun HatailSmsSheet(model: HatailSmsSettings, onDismiss: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val history by model.history.collectAsStateWithLifecycle()
    val commands by model.commands.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        model.load()
        while (isActive) {
            model.refreshHistory()
            delay(2_000)
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.resumeConfigured()
        model.load()
    }
    var url by rememberSaveable(state.url) { mutableStateOf(state.url) }
    var device by rememberSaveable(state.device) { mutableStateOf(state.device) }
    var tracker by rememberSaveable(state.tracker) { mutableStateOf(state.tracker) }
    var token by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("RCONF") }
    var selected by remember { mutableStateOf(st904Commands.first { it.template == "RCONF" }) }
    var catalogOpen by remember { mutableStateOf(false) }
    var confirmSend by remember { mutableStateOf(false) }
    var pendingSend by remember { mutableStateOf<String?>(null) }
    val sendPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val confirmed = pendingSend
        pendingSend = null
        if (granted && confirmed != null) model.sendCommand(confirmed)
    }
    if (confirmSend) {
        AlertDialog(
            onDismissRequest = { confirmSend = false },
            title = { Text("Enviar SMS al ST-904") },
            text = { Text("Destino: ${state.tracker}\nComando: $command\nSe usará la SIM SMS predeterminada del móvil.") },
            confirmButton = { TextButton(onClick = { confirmSend = false; pendingSend = command; sendPermission.launch(Manifest.permission.SEND_SMS) }) { Text("Enviar") } },
            dismissButton = { TextButton(onClick = { confirmSend = false }) { Text("Cancelar") } },
        )
    }
    HAModalBottomSheet(bottomSheetState = rememberHAModalBottomSheetState(skipPartiallyExpanded = true), onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().consumeSheetScrollFling().verticalScroll(rememberScrollState()).padding(HADimens.SPACE4),
            verticalArrangement = Arrangement.spacedBy(HADimens.SPACE3),
        ) {
            Text("Gateway SMS · ST-904", style = HATextStyle.HeadlineMedium)
            Text("Comandos SMS directos y recepción de avisos del ST-904.")
            if (state.tracker.isNotBlank()) {
                Text("Comandos para ${state.tracker}")
                HAPlainButton(selected.label, { catalogOpen = true })
                DropdownMenu(expanded = catalogOpen, onDismissRequest = { catalogOpen = false }) {
                    st904Commands.forEach { preset ->
                        DropdownMenuItem(text = { Text(preset.label) }, onClick = {
                            selected = preset
                            command = preset.template
                            catalogOpen = false
                        })
                    }
                }
                Text(selected.description)
                Text(selected.notes)
                OutlinedTextField(command, { command = it }, label = { Text("Comando SMS") })
                HAAccentButton("Enviar comando", { confirmSend = true }, enabled = command.isNotBlank() && !command.contains('{'))
            }
            if (!state.receiving || !state.haManual || !state.haAutomatic) {
                HAPlainButton("Activar permisos SMS", {
                    permissions.launch(
                        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.POST_NOTIFICATIONS)
                        else arrayOf(
                            Manifest.permission.SEND_SMS,
                            Manifest.permission.RECEIVE_SMS,
                        ),
                    )
                }, enabled = state.tracker.isNotBlank())
            }
            Text("Órdenes de Casa: ${state.manualStatus}")
            Text("Actualización de IP: ${state.haStatus}")
            Text("Historial de SMS", style = HATextStyle.HeadlineMedium)
            if (history.isEmpty() && commands.isEmpty()) Text("Aquí aparecerán los comandos y las respuestas del ST-904.")
            val events = history.map { it.receivedAt to it } + commands.map { it.claimedAt to it }
            events.sortedByDescending { it.first }.take(100).forEach { (time, event) ->
                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time)))
                when (event) {
                    is SmsHistoryRecord -> {
                        val status = if (event.uploaded) {
                            "Respuesta · guardada en el servidor"
                        } else {
                            "Respuesta · pendiente de sincronizar"
                        }
                        Text(status)
                        SelectionContainer { Text(event.body) }
                    }
                    is SmsOutgoingClaim -> {
                        Text(when (event.state) {
                            "sent" -> "Comando · enviado por Android"
                            "failed" -> "Comando · error de envío"
                            else -> "Comando · envío pendiente de confirmar"
                        })
                        SelectionContainer { Text(event.commandText) }
                    }
                }
            }
            OutlinedTextField(url, { url = it }, label = { Text("URL móvil del servidor") }, singleLine = true)
            OutlinedTextField(device, { device = it }, label = { Text("Identificador del dispositivo") }, singleLine = true)
            OutlinedTextField(tracker, { tracker = it }, label = { Text("Número del ST-904") }, singleLine = true)
            OutlinedTextField(
                token, { token = it }, label = { Text(if (state.hasToken) "Token (vacío para conservar)" else "Token del dispositivo") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true,
            )
            Text("Registrar crea un dispositivo nuevo en una cuenta existente. Si falla la respuesta, comprueba el servidor antes de reintentar.")
            OutlinedTextField(username, { username = it }, label = { Text("Usuario del gateway") }, singleLine = true)
            OutlinedTextField(password, { password = it }, label = { Text("Contraseña del gateway") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            HAPlainButton("Recuperar respuestas del servidor", {
                model.recoverHistory(username, password)
                password = ""
            }, enabled = state.hasToken && username.isNotBlank() && password.isNotBlank())
            HAPlainButton("Registrar móvil", { model.register(url, tracker, username, password); password = "" }, enabled = state.loaded && !state.registering && !state.hasToken)
            if (state.message.isNotBlank()) Text(state.message)
            HAAccentButton("Guardar", { model.save(url, device.trim(), tracker, token); token = "" }, enabled = state.loaded && !state.registering && !state.receiving)
            if (state.hasToken) HAPlainButton("Comprobar conexión", model::verify)
            HAPlainButton("Cerrar", onDismiss)
        }
    }
}
