package io.homeassistant.companion.android.hatail

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock

/** Rest uses network fixes plus periodic GPS probes; significant motion wakes GPS immediately where supported. */
internal class HatailAdaptiveLocation(
    context: Context,
    private val config: TraccarConfig,
    private val listener: LocationListener,
) {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val motion = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private val policy = AdaptiveTrackingPolicy(SystemClock.elapsedRealtime())
    private var anchor: Location? = null
    private var mode: Pair<Boolean, Boolean>? = null
    private var stopped = false
    private val trigger = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            if (stopped) return
            policy.movement(SystemClock.elapsedRealtime())
            refresh()
            arm()
        }
    }
    private fun arm() {
        runCatching { motion?.let { sensors.requestTriggerSensor(trigger, it) } }
    }
    fun start() {
        arm()
        refresh()
    }
    fun refresh() {
        if (stopped) return
        val gps = policy.gpsRequired(SystemClock.elapsedRealtime())
        val current = gps to policy.resting
        if (current == mode) return
        locations.removeUpdates(listener)
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (provider !in locations.allProviders || (provider == LocationManager.GPS_PROVIDER && !gps)) continue
            locations.requestLocationUpdates(
                provider,
                if (policy.resting &&
                    provider != LocationManager.GPS_PROVIDER
                ) {
                    120_000L
                } else {
                    config.intervalSeconds * 1000
                },
                if (policy.resting) 0f else config.distanceMeters,
                listener,
                Looper.getMainLooper(),
            )
        }
        mode = current
    }
    fun accept(location: Location): Boolean {
        if (!location.hasAccuracy() || location.accuracy > config.accuracyMeters) return false
        val now = SystemClock.elapsedRealtime()
        if (now - location.elapsedRealtimeNanos / 1_000_000 !in 0..120_000L) return false
        val previous = anchor
        val moved = previous != null &&
            previous.distanceTo(location) >
            maxOf(50f, previous.accuracy + location.accuracy)
        val moving = location.hasSpeed() &&
            location.speed >= 1.5f &&
            (!location.hasSpeedAccuracy() || location.speedAccuracyMetersPerSecond < location.speed)
        if (previous == null || moved || moving) {
            anchor = Location(location)
            policy.movement(now)
        }
        refresh()
        return policy.shouldReport(now, config.intervalSeconds * 1000)
    }
    fun stop() {
        stopped = true
        runCatching { motion?.let { sensors.cancelTriggerSensor(trigger, it) } }
        locations.removeUpdates(listener)
    }
}
