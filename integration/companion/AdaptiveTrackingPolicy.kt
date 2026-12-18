package io.homeassistant.companion.android.hatail

/** Elapsed time only: clock/time-zone changes must not keep GPS awake. */
internal class AdaptiveTrackingPolicy(private val started: Long) {
    private var lastMovement = started
    private var lastProbe = started
    private var probeUntil = started
    private var lastReport: Long? = null
    var resting = false
        private set

    fun movement(now: Long) {
        lastMovement = now
        if (resting) lastReport = null
        resting = false
    }

    fun gpsRequired(now: Long): Boolean {
        resting = now - lastMovement >= 5 * 60_000L
        if (!resting) return true
        if (now - lastProbe >= 15 * 60_000L) {
            lastProbe = now
            probeUntil = now + 90_000L
        }
        return now < probeUntil
    }

    fun shouldReport(now: Long, movingInterval: Long): Boolean {
        val interval = if (resting) 15 * 60_000L else movingInterval
        if (lastReport?.let { now - it < interval } == true) return false
        lastReport = now
        return true
    }
}
