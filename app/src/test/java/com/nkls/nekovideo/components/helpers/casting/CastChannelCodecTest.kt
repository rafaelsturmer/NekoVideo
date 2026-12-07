package com.nkls.nekovideo.components.helpers.casting

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class CastChannelCodecTest {

    @Test
    fun roundTripsStringPayloadMessage() {
        val original = CastChannelCodec.CastMessage(
            protocolVersion = 0,
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.receiver",
            payloadType = CastChannelCodec.PayloadType.STRING,
            payloadUtf8 = """{"type":"LAUNCH","appId":"CC1AD845","requestId":1}"""
        )

        val bytes = CastChannelCodec.encode(original)
        val decoded = CastChannelCodec.decode(bytes)

        assertEquals(original, decoded)
    }

    @Test
    fun roundTripsFramedMessagesWithUtf8AndBinary() {
        val msg1 = CastChannelCodec.CastMessage(
            sourceId = "sender-0",
            destinationId = "transport-1",
            namespace = "urn:x-cast:com.google.cast.media",
            payloadType = CastChannelCodec.PayloadType.STRING,
            payloadUtf8 = """{"title":"Episódio 01 — Ação"}"""
        )
        val msg2 = CastChannelCodec.CastMessage(
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.tp.heartbeat",
            payloadType = CastChannelCodec.PayloadType.BINARY,
            payloadBinary = byteArrayOf(1, 2, 3, 4, 5)
        )

        val buffer = ByteArrayOutputStream()
        CastChannelCodec.writeFrame(buffer, msg1)
        CastChannelCodec.writeFrame(buffer, msg2)

        val input = ByteArrayInputStream(buffer.toByteArray())
        val read1 = CastChannelCodec.readFrame(input)
        val read2 = CastChannelCodec.readFrame(input)
        val eof = CastChannelCodec.readFrame(input)

        assertEquals(msg1, read1)
        assertEquals(msg2.sourceId, read2?.sourceId)
        assertArrayEquals(msg2.payloadBinary, read2?.payloadBinary)
        assertNull(eof)
    }
}
