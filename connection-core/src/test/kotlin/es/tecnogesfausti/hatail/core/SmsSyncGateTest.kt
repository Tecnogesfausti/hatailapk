package es.tecnogesfausti.hatail.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsSyncGateTest {
    @Test fun concurrentTriggersHaveOneOwnerAndOneFollowUp() {
        val gate = SmsSyncGate()
        val start = CountDownLatch(1)
        val owners = AtomicInteger()
        val threads = List(32) {
            Thread {
                start.await()
                if (gate.request()) owners.incrementAndGet()
            }.apply { start() }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, owners.get())
        assertTrue(gate.completePass())
        assertFalse(gate.completePass())
    }

    @Test fun failureReleasesOwnerForRetry() {
        val gate = SmsSyncGate()
        assertTrue(gate.request())
        assertFalse(gate.request())
        gate.failed()
        assertTrue(gate.request())
        assertFalse(gate.completePass())
    }
}
