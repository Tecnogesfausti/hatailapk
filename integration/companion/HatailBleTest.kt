package io.homeassistant.companion.android.hatail

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.UUID

/** Direct BLE command; transport confirmation does not confirm the motor's state. */
@SuppressLint("MissingPermission")
internal class HatailBleTest(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val serviceId = UUID.fromString("b88e0001-57f2-48a3-a14e-8d51c02ac001")
    private val characteristicId = UUID.fromString("b88e0002-57f2-48a3-a14e-8d51c02ac001")
    @Volatile private var connection: BluetoothGatt? = null
    private var result: ((Boolean) -> Unit)? = null
    private var value: Byte = 0
    private var attempts = 0
    @Volatile private var writeStarted = false
    private val timeout = Runnable { failed("tiempo de espera") }

    fun send(command: ShakeCommand, callback: (Boolean) -> Unit) {
        if (result != null) { callback(false); return }
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            callback(false)
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) { callback(false); return }
        value = if (command == ShakeCommand.OPEN) 1 else 2
        result = callback
        attempts = 0
        connect()
    }

    private fun connect() {
        if (result == null) return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) { finish(false); return }
        attempts++
        writeStarted = false
        try {
            val address = "__HATAIL_BLE_ADDRESS__"
            if (!android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address)) { finish(false); return }
            val device = adapter.getRemoteDevice(address)
            connection = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            if (connection == null) failed("no se pudo iniciar conexión") else handler.postDelayed(timeout, 12_000)
        } catch (_: RuntimeException) { failed("error al iniciar conexión") }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (connection !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post { if (connection === gatt) failed("conexión status=$status estado=$newState") }
            } else if (newState == BluetoothProfile.STATE_CONNECTED && !gatt.discoverServices()) {
                handler.post { if (connection === gatt) failed("descubrimiento no iniciado") }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (connection !== gatt) return
            val characteristic = gatt.getService(serviceId)?.getCharacteristic(characteristicId)
            if (status != BluetoothGatt.GATT_SUCCESS || characteristic == null) { handler.post { if (connection === gatt) failed("servicio no disponible status=$status") }; return }
            writeStarted = true
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(characteristic, byteArrayOf(value), BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == 0
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = byteArrayOf(value)
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
            if (!started) handler.post { if (connection === gatt) failed("escritura no iniciada") }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (characteristic.uuid == characteristicId) handler.post {
                if (connection === gatt) {
                    if (status == BluetoothGatt.GATT_SUCCESS) finish(true) else failed("escritura status=$status")
                }
            }
        }
    }

    private fun failed(reason: String) {
        if (result == null) return
        Log.w("HatailBleTest", "Intento $attempts: $reason")
        handler.removeCallbacks(timeout)
        runCatching { connection?.disconnect(); connection?.close() }
        connection = null
        if (!writeStarted && attempts < 3) handler.postDelayed({ connect() }, 1000) else finish(false)
    }

    private fun finish(success: Boolean) {
        handler.removeCallbacks(timeout)
        val callback = result ?: return
        result = null
        runCatching { connection?.disconnect(); connection?.close() }
        connection = null
        callback(success)
    }

    fun close() { finish(false) }
}
