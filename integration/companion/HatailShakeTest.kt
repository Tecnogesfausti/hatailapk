package io.homeassistant.companion.android.hatail

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.media.AudioAttributes
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.homeassistant.companion.android.common.compose.composable.HAPlainButton
import kotlin.math.sqrt
import java.util.Locale

internal const val SHAKE_ACTION = "hatail.traccar.SHAKE_CONFIG"
private const val PREFS = "hatail_shake_test"
// Real motor control must be deliberately enabled; do not migrate the old test setting.
private const val ENABLED = "control_ble_enabled"

internal fun shakeEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    .getBoolean(ENABLED, false)

@Composable
internal fun HatailShakeTest() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(shakeEnabled(context)) }
    Text("Control BLE de la cancela: tres sacudidas solicitan abrir y cuatro cerrar. Si ya se mueve o prepara una maniobra, cualquier orden la para. Requiere seguimiento Traccar y permiso de dispositivos cercanos.")
    HAPlainButton(if (enabled) "Desactivar control por sacudida" else "Activar control por sacudida", {
        enabled = !enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, enabled).apply()
        context.startService(Intent(context, HatailTraccarService::class.java).setAction(SHAKE_ACTION))
    })
    if (enabled) Text("Control activado: las sacudidas pueden mover la cancela. Con pantalla apagada la respuesta depende del teléfono.")
}

internal class ShakeDetector(private val context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private val handler = Handler(Looper.getMainLooper())
    private val motion = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private var active = false
    private val pattern = ShakePattern()
    private val ble = HatailBleTest(context)
    private val finishPattern = Runnable {
        val command = pattern.finish(SystemClock.elapsedRealtime()) ?: return@Runnable
        ble.send(command) { success ->
            if (!active) return@send
            val phrase = if (!success) "Orden Bluetooth fallida" else "Orden Bluetooth enviada"
            if (speechReady) speech?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "hatail-shake")
            else Log.w("HatailShake", "Motor de voz no disponible: $phrase")
            Log.i("HatailShake", phrase)
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (active && intent?.action == Intent.ACTION_SCREEN_ON) {
                sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                    sensors.registerListener(this@ShakeDetector, it, SensorManager.SENSOR_DELAY_GAME)
                }
            }
        }
    }
    private val trigger = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            if (!active) return
            sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensors.registerListener(this@ShakeDetector, it, SensorManager.SENSOR_DELAY_UI)
            }
            handler.postDelayed({
                if (active) {
                    if (!context.getSystemService(PowerManager::class.java).isInteractive) {
                        sensors.unregisterListener(this@ShakeDetector)
                    }
                    armMotion()
                }
            }, 10_000)
        }
    }

    private fun armMotion() {
        if (active && motion != null) sensors.requestTriggerSensor(trigger, motion)
    }
    fun start(): Boolean {
        stop()
        val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        active = true
        speech = TextToSpeech(context) { status ->
            speechReady = status == TextToSpeech.SUCCESS
            if (speechReady) {
                speech?.language = Locale.forLanguageTag("es-ES")
                speech?.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
            }
        }
        if (!sensors.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)) {
            stop()
            return false
        }
        context.registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
        armMotion()
        return true
    }

    fun stop() {
        sensors.unregisterListener(this)
        if (active) runCatching { context.unregisterReceiver(screenReceiver) }
        active = false
        pattern.reset()
        handler.removeCallbacksAndMessages(null)
        if (motion != null) sensors.cancelTriggerSensor(trigger, motion)
        ble.close()
        speech?.shutdown()
        speech = null
        speechReady = false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val now = SystemClock.elapsedRealtime()
        if (pattern.sample(sqrt(x * x + y * y + z * z), now)) {
            handler.removeCallbacks(finishPattern)
            handler.postDelayed(finishPattern, 750)
        }
    }
}
