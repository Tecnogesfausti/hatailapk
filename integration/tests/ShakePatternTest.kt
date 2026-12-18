package io.homeassistant.companion.android.hatail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShakePatternTest {
    private fun peaks(pattern: ShakePattern, count: Int) {
        repeat(count) { i ->
            pattern.sample(30f, 1000L + i * 250)
            pattern.sample(10f, 1100L + i * 250)
        }
    }

    @Test fun `three peaks produce open only after waiting for a fourth`() {
        val pattern = ShakePattern()
        peaks(pattern, 3)
        assertNull(pattern.finish(2100))
        assertEquals(ShakeCommand.OPEN, pattern.finish(2200))
    }

    @Test fun `four peaks produce close without first producing open`() {
        val pattern = ShakePattern()
        peaks(pattern, 4)
        assertNull(pattern.finish(2100))
        assertEquals(ShakeCommand.CLOSE, pattern.finish(2450))
    }

    @Test fun `ordinary movement and excess peaks do not produce commands`() {
        val pattern = ShakePattern()
        pattern.sample(19f, 800)
        peaks(pattern, 5)
        assertNull(pattern.finish(3000))
    }
}
