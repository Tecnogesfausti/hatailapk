package es.tecnogesfausti.hatail.core

/** Coalesces triggers while a single in-process sync owns the drain. */
class SmsSyncGate {
    private var running = false
    private var pending = false

    @Synchronized
    fun request(): Boolean {
        if (running) {
            pending = true
            return false
        }
        running = true
        return true
    }

    /** A true result keeps ownership and requires another pass. */
    @Synchronized
    fun completePass(): Boolean {
        check(running)
        if (pending) {
            pending = false
            return true
        }
        running = false
        return false
    }

    /** The caller must arrange a persistent retry after an error or cancellation. */
    @Synchronized
    fun failed() {
        check(running)
        running = false
        pending = false
    }
}
