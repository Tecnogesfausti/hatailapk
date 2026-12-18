package io.homeassistant.companion.android.hatail

internal enum class ShakeCommand { OPEN, CLOSE }

/** A sequence is classified after a short quiet period so three peaks cannot preempt four. */
internal class ShakePattern {
    private var armed = true
    private var firstPeak = 0L
    private var lastPeak = 0L
    private var peaks = 0
    private var lastDetection = Long.MIN_VALUE / 2

    fun sample(acceleration: Float, timeMs: Long): Boolean {
        if (acceleration < 16f) armed = true
        if (!armed || acceleration < 27f || timeMs - lastDetection < 1500) return false
        armed = false
        if (peaks == 0 || timeMs - firstPeak > 2000 || timeMs - lastPeak > 700) {
            firstPeak = timeMs
            peaks = 1
        } else if (timeMs - lastPeak >= 100) {
            peaks++
        } else {
            return false
        }
        lastPeak = timeMs
        return true
    }

    fun finish(timeMs: Long): ShakeCommand? {
        if (peaks == 0 || timeMs - lastPeak < 700) return null
        val result = when (peaks) {
            3 -> ShakeCommand.OPEN
            4 -> ShakeCommand.CLOSE
            else -> null
        }
        peaks = 0
        if (result != null) lastDetection = timeMs
        return result
    }

    fun reset() { armed = true; peaks = 0 }
}
