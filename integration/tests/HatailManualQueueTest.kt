package io.homeassistant.companion.android.hatail

import dagger.hilt.android.testing.HiltTestApplication
import java.time.Instant
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HatailManualQueueTest {
    @Test fun `acknowledgement must confirm id state and client ownership`() {
        val body = """{"id":"one","state":"received","client_id":"this-phone"}"""
        verifyManualAck(body, "one", "received", "this-phone")
        assertThrows(IllegalArgumentException::class.java) { verifyManualAck(body, "other", "received", "this-phone") }
        assertThrows(IllegalArgumentException::class.java) { verifyManualAck(body, "one", "sent", "this-phone") }
        assertThrows(IllegalArgumentException::class.java) { verifyManualAck(body, "one", "received", "other-phone") }
    }

    @Test fun `proposed RCONF payload validates without sensitive confirmation`() {
        val order = parseManualOrder(JSONObject("""{
            "id":"request-1","command":"RCONF","sms":"RCONF",
            "created_at":"2026-11-07T13:00:00Z","expires_at":"2026-11-07T14:00:00Z"
        }"""))
        order.validate(Instant.parse("2026-11-07T13:30:00Z"))
    }
}
