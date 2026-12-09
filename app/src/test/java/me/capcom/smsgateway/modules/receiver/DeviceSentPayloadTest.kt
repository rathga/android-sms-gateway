package me.capcom.smsgateway.modules.receiver

import com.google.gson.GsonBuilder
import me.capcom.smsgateway.extensions.configure
import me.capcom.smsgateway.modules.receiver.data.SentMessage
import me.capcom.smsgateway.modules.webhooks.payload.MessageDeviceSentPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

class DeviceSentPayloadTest {
    private fun payload(
        ownPackage: String,
        creator: String?,
    ): MessageDeviceSentPayload? = deviceSentPayload(
        ownPackage = ownPackage,
        message = SentMessage(
            id = 1L,
            address = "+15555215554",
            body = "Hello",
            date = Date(1_700_000_000_000L),
            subscriptionId = 7,
            creator = creator,
        ),
        simNumber = 2,
        sender = "+15555215556",
    )

    @Test
    fun `row written by the gateway itself is skipped`() {
        assertNull(payload(ownPackage = "me.capcom.smsgateway", creator = "me.capcom.smsgateway"))
    }

    @Test
    fun `row written by another app is emitted`() {
        assertNotNull(
            payload(ownPackage = "me.capcom.smsgateway", creator = "com.google.android.apps.messaging")
        )
    }

    @Test
    fun `row with empty creator is emitted`() {
        assertNotNull(payload(ownPackage = "me.capcom.smsgateway", creator = ""))
        assertNotNull(payload(ownPackage = "me.capcom.smsgateway", creator = null))
    }

    @Test
    fun `row maps to payload fields`() {
        val payload = deviceSentPayload(
            ownPackage = "me.capcom.smsgateway",
            message = SentMessage(
                id = 42L,
                address = "+15555215554",
                body = "Hello",
                date = Date(1_700_000_000_000L),
                subscriptionId = 7,
                creator = "com.google.android.apps.messaging",
            ),
            simNumber = 2,
            sender = "+15555215556",
        )!!

        assertEquals("42", payload.messageId)
        assertEquals("+15555215556", payload.sender)
        assertEquals("+15555215554", payload.recipient)
        assertEquals("+15555215554", payload.phoneNumber)
        assertEquals(2, payload.simNumber)
        assertEquals("Hello", payload.message)
        assertEquals(Date(1_700_000_000_000L), payload.sentAt)
    }

    @Test
    fun `payload with every field set serializes with the documented field names`() {
        val payload = deviceSentPayload(
            ownPackage = "me.capcom.smsgateway",
            message = SentMessage(
                id = 1L,
                address = "+15555215554",
                body = "Hello",
                date = Date(1_700_000_000_000L),
                subscriptionId = 7,
                creator = "com.google.android.apps.messaging",
            ),
            simNumber = 2,
            sender = "+15555215556",
        )!!

        val json = GsonBuilder().configure().create()
            .toJsonTree(payload).asJsonObject

        assertEquals(
            setOf(
                "messageId",
                "sender",
                "recipient",
                "simNumber",
                "message",
                "sentAt",
                "phoneNumber",
            ),
            json.keySet(),
        )
    }
}
