package io.homeassistant.companion.android.hatail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HatailSt904TargetTest {
    @Test fun `HA decimal port becomes an integer SMS command`() {
        assertEquals("8040000 203.0.113.42 5013", st904Target("203.0.113.42", "5013.0", "revision1").command)
    }

    @Test fun `rejects malformed private or injected addresses and non integer ports`() {
        for (ip in listOf("192.168.1.2", "100.64.0.2", "127.0.0.1", "203.0.113.42 RESET", "0203.0.113.42", "256.0.0.1")) {
            assertThrows(IllegalArgumentException::class.java) { st904Target(ip, "5013", "revision1") }
        }
        assertThrows(IllegalArgumentException::class.java) { st904Target("203.0.113.42", "65536", "revision1") }
        assertThrows(ArithmeticException::class.java) { st904Target("203.0.113.42", "5013.5", "revision1") }
        assertThrows(IllegalArgumentException::class.java) { st904Target("203.0.113.42", "5013", "unknown") }
    }
}
