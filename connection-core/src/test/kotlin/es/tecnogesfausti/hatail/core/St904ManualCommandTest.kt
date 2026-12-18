package es.tecnogesfausti.hatail.core

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class St904ManualCommandTest {
    private val now = Instant.parse("2026-11-07T12:00:00Z")
    private fun order(key: String = "RCONF", text: String = "RCONF", confirmed: Boolean = false) = St904ManualCommand(
        "request-1", key, text, now.minusSeconds(10), now.plusSeconds(600), confirmed,
    )

    @Test fun `request id remains stable but content fingerprint detects replacement`() {
        val first = order()
        val changed = order("CHECK_SIM", "CHECK")
        assertEquals(first.smsId(1, "+34123"), changed.smsId(1, "+34123"))
        assertNotEquals(first.fingerprint(), changed.fingerprint())
        assertNotEquals(first.smsId(1, "+34123"), first.smsId(2, "+34123"))
    }

    @Test fun `validates every original catalog command`() {
        val commands = mapOf(
            "POS_SMS" to "6690000", "ADMIN_SET_1" to "+346001112220000 1",
            "VOICE_MONITOR_66" to "66", "ADMIN_CANCEL_D101" to "D101#", "SPEED_SET" to "1220000 070",
            "SPEED_CANCEL" to "1220000 0", "SHAKE_SET" to "1810000T10", "SHAKE_CANCEL" to "1800000",
            "MODE_WORK" to "WORK0000", "MODE_MOVE" to "MOVE0000", "MODE_STANDBY" to "STANDBY0000",
            "RCONF" to "RCONF", "MODE_GPRS" to "7100000", "MODE_SMS" to "7000000", "RESET" to "RESET",
            "APN_SET" to "8030000 internet", "APN_USER_PASS" to "8030000 internet user pass",
            "SERVER_SET" to "8040000 203.0.113.42 5013", "TIMEZONE" to "8960000 E01",
            "CHECK_SIM" to "CHECK", "FACTORY" to "FACTORY",
        )
        commands.forEach { (key, text) -> order(key, text, true).validate(now) }
    }

    @Test fun `rejects expired commands unconfirmed resets and mismatched or injected text`() {
        assertThrows(IllegalArgumentException::class.java) { order().copy(expiresAt = now).validate(now) }
        assertThrows(IllegalArgumentException::class.java) { order("FACTORY", "FACTORY").validate(now) }
        assertThrows(IllegalArgumentException::class.java) { order("RCONF", "RESET").validate(now) }
        assertThrows(IllegalArgumentException::class.java) { order("RCONF", "RCONF\nFACTORY").validate(now) }
        assertThrows(IllegalArgumentException::class.java) { order("SERVER_SET", "8040000 {HOST} 5013", true).validate(now) }
        assertThrows(IllegalArgumentException::class.java) { order("SERVER_SET", "8040000 256.1.1.1 5013", true).validate(now) }
        assertThrows(IllegalArgumentException::class.java) { order("SERVER_SET", "8040000 example.com 65536", true).validate(now) }
    }
}
