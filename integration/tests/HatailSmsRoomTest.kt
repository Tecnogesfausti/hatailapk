package io.homeassistant.companion.android.hatail

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HatailSmsRoomTest {
    @Test fun `manual request identity is scoped to the HA server and cannot be overwritten`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), SmsDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.sms()
            val first = SmsManualReceipt(1, "request", "sms1", "fingerprint1", "+34123", "RCONF", 100, 1000)
            dao.rememberManual(first)
            assertEquals(-1L, dao.rememberManual(first.copy(fingerprint = "different", smsId = "sms2")))
            assertEquals(first, dao.manualReceipt(1, "request"))
            dao.rememberManual(first.copy(serverId = 2, smsId = "sms3"))
            assertEquals("sms3", dao.manualReceipt(2, "request")?.smsId)
        } finally {
            db.close()
        }
    }

    @Test fun `claims are unique and incoming remains until acknowledged`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), SmsDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.sms()
            assertTrue(dao.claim(SmsOutgoingClaim("msg", 100, commandText = "CHECK")) != -1L)
            assertEquals("CHECK", dao.recentCommands().single().commandText)
            assertEquals(-1L, dao.claim(SmsOutgoingClaim("msg", 200)))
            assertEquals(100L, dao.claimFor("msg")?.claimedAt)
            dao.setState("msg", "sent", 300)
            assertEquals("sent", dao.pendingStates(10).single().state)
            dao.acknowledgeState("msg", "sent", 299)
            assertEquals(1, dao.pendingStates(10).size)
            dao.acknowledgeState("msg", "sent", 300)
            assertTrue(dao.pendingStates(10).isEmpty())
            dao.quarantine(SmsUnsupportedOrder("bad", "unsupported format", 400))
            assertEquals("unsupported format", dao.unsupported("bad")?.reason)
            val incoming = SmsIncomingRecord("one", "+34123", "reply", 100)
            dao.capture(incoming)
            assertEquals(-1L, dao.queueIncoming(incoming))
            assertEquals(listOf(incoming), dao.pendingIncoming(10))
            dao.uploadAccepted("one")
            assertTrue(dao.pendingIncoming(10).isEmpty())
            assertEquals("reply", dao.history().first().single().body)
            assertTrue(dao.history().first().single().uploaded)
            dao.capture(incoming)
            assertEquals(1, dao.history().first().size)
        } finally {
            db.close()
        }
    }
}
