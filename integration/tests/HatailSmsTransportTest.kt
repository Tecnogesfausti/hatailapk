package io.homeassistant.companion.android.hatail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HatailSmsTransportTest {
    private val tailnet = "house.ts.net"

    @Test fun acceptsPrivateMobileApiAndNormalizesTrailingSlash() {
        assertEquals(
            "http://100.100.10.1:3000/api/mobile/v1",
            validateSmsGateway(SmsGatewayConfig("http://100.100.10.1:3000/api/mobile/v1/", "token"), tailnet).mobileUrl,
        )
    }

    @Test fun rejectsPublicUrlsAndCredentialInjection() {
        listOf(
            SmsGatewayConfig("https://example.com/api/mobile/v1", "token"),
            SmsGatewayConfig("http://100.100.10.1:3000/api/mobile/v1?secret=1", "token"),
            SmsGatewayConfig("http://100.100.10.1:3000/api/mobile/v1", "token\r\nHeader: x"),
            SmsGatewayConfig("http://100.100.10.1:3000/api/mobile/v1", ""),
        ).forEach { config -> assertThrows(IllegalArgumentException::class.java) { validateSmsGateway(config, tailnet) } }
    }
}
