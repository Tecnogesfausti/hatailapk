package io.homeassistant.companion.android.hatail

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdaptiveTrackingPolicyTest {
    @Test fun `rest stops GPS and probes periodically without permanently waking it`() {
        val policy = AdaptiveTrackingPolicy(0)
        assertTrue(policy.gpsRequired(0))
        assertFalse(policy.gpsRequired(300000))
        assertTrue(policy.gpsRequired(900000))
        assertFalse(policy.gpsRequired(990000))
        policy.movement(1000000)
        assertTrue(policy.gpsRequired(1000000))
    }

    @Test fun `rest reduces reports and movement restores the configured interval`() {
        val policy = AdaptiveTrackingPolicy(0)
        assertTrue(policy.shouldReport(0, 60000))
        policy.movement(10000)
        assertFalse(policy.shouldReport(10000, 60000))
        policy.gpsRequired(400000)
        assertFalse(policy.shouldReport(400000, 60000))
        assertTrue(policy.shouldReport(900000, 60000))
        policy.movement(901000)
        assertTrue(policy.shouldReport(901000, 60000))
    }
}
