package io.homeassistant.companion.android.hatail

import dagger.hilt.android.testing.HiltTestApplication
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HatailSmsDeviceTest {
    @Test fun `registration requires both identifier and token`() {
        assertEquals("dev1" to "secret", parseSmsRegistration("""{"id":"dev1","token":"secret"}"""))
        assertThrows(IOException::class.java) { parseSmsRegistration("""{"id":"dev1"}""") }
        assertThrows(IOException::class.java) { parseSmsRegistration("""{"token":"secret"}""") }
        assertThrows(IOException::class.java) { parseSmsRegistration("""{"id":"dev1","token":null}""") }
    }

    @Test fun `requires authenticated device to match the configured id`() {
        verifySmsDeviceResponse("""{"device":{"id":"dev1"}}""", "dev1")
        assertThrows(IOException::class.java) { verifySmsDeviceResponse("""{"device":{"id":"other"}}""", "dev1") }
        assertThrows(IOException::class.java) { verifySmsDeviceResponse("""{"externalIp":"ignored"}""", "dev1") }
    }
}
