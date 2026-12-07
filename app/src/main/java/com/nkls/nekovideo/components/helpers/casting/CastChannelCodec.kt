package com.nkls.nekovideo.components.helpers.casting

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Pure-Kotlin protobuf encoder/decoder for Cast v2 `CastMessage` frames.
 *
 * Wire format: 4-byte big-endian unsigned length prefix followed by the
 * serialized `extensions.api.cast_channel.CastMessage` protobuf payload.
 */
object CastChannelCodec {
    private const val MAX_FRAME_SIZE_BYTES = 1024 * 1024

    enum class PayloadType(val wireValue: Int) {
        STRING(0),
        BINARY(1);

        companion object {
            fun fromWire(value: Int): PayloadType =
                entries.firstOrNull { it.wireValue == value } ?: STRING
        }
    }

    data class CastMessage(
        val protocolVersion: Int = 0, // CASTV2_1_0 = 0
        val sourceId: String,
        val destinationId: String,
        val namespace: String,
        val payloadType: PayloadType = PayloadType.STRING,
        val payloadUtf8: String? = null,
        val payloadBinary: ByteArray? = null
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CastMessage) return false
            return protocolVersion == other.protocolVersion &&
                sourceId == other.sourceId &&
                destinationId == other.destinationId &&
                namespace == other.namespace &&
                payloadType == other.payloadType &&
                payloadUtf8 == other.payloadUtf8 &&
                payloadBinary.contentEquals(other.payloadBinary)
        }

        override fun hashCode(): Int {
            var result = protocolVersion
            result = 31 * result + sourceId.hashCode()
            result = 31 * result + destinationId.hashCode()
            result = 31 * result + namespace.hashCode()
            result = 31 * result + payloadType.hashCode()
            result = 31 * result + (payloadUtf8?.hashCode() ?: 0)
            result = 31 * result + (payloadBinary?.contentHashCode() ?: 0)
            return result
        }
    }

    fun encode(message: CastMessage): ByteArray {
        val out = ByteArrayOutputStream(256)
        writeVarintField(out, 1, message.protocolVersion)
        writeStringField(out, 2, message.sourceId)
        writeStringField(out, 3, message.destinationId)
        writeStringField(out, 4, message.namespace)
        writeVarintField(out, 5, message.payloadType.wireValue)
        message.payloadUtf8?.let { writeStringField(out, 6, it) }
        message.payloadBinary?.let { writeBytesField(out, 7, it) }
        return out.toByteArray()
    }

    fun writeFrame(output: OutputStream, message: CastMessage) {
        val payload = encode(message)
        val header = ByteBuffer.allocate(4).putInt(payload.size).array()
        output.write(header)
        output.write(payload)
        output.flush()
    }

    fun readFrame(input: InputStream): CastMessage? {
        val dataIn = DataInputStream(input)
        val length = try {
            dataIn.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (length <= 0 || length > MAX_FRAME_SIZE_BYTES) {
            throw IllegalStateException("Invalid CastMessage frame length: $length")
        }
        val payload = ByteArray(length)
        dataIn.readFully(payload)
        return decode(payload)
    }

    fun decode(bytes: ByteArray): CastMessage {
        var protocolVersion = 0
        var sourceId = ""
        var destinationId = ""
        var namespace = ""
        var payloadType = PayloadType.STRING
        var payloadUtf8: String? = null
        var payloadBinary: ByteArray? = null

        var index = 0
        while (index < bytes.size) {
            val (tag, nextIdx) = readVarint(bytes, index)
            index = nextIdx
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07

            when (wireType) {
                0 -> {
                    val (value, afterVarint) = readVarint(bytes, index)
                    index = afterVarint
                    when (fieldNumber) {
                        1 -> protocolVersion = value
                        5 -> payloadType = PayloadType.fromWire(value)
                    }
                }
                2 -> {
                    val (len, afterLen) = readVarint(bytes, index)
                    if (len < 0 || afterLen + len > bytes.size) {
                        throw IllegalStateException("Truncated length-delimited field $fieldNumber")
                    }
                    val slice = bytes.copyOfRange(afterLen, afterLen + len)
                    index = afterLen + len
                    when (fieldNumber) {
                        2 -> sourceId = slice.toString(Charsets.UTF_8)
                        3 -> destinationId = slice.toString(Charsets.UTF_8)
                        4 -> namespace = slice.toString(Charsets.UTF_8)
                        6 -> payloadUtf8 = slice.toString(Charsets.UTF_8)
                        7 -> payloadBinary = slice
                    }
                }
                1 -> index += 8
                5 -> index += 4
                else -> throw IllegalStateException("Unsupported protobuf wire type: $wireType")
            }
        }

        return CastMessage(
            protocolVersion = protocolVersion,
            sourceId = sourceId,
            destinationId = destinationId,
            namespace = namespace,
            payloadType = payloadType,
            payloadUtf8 = payloadUtf8,
            payloadBinary = payloadBinary
        )
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Int) {
        writeVarint(out, (fieldNumber shl 3) or 0)
        writeVarint(out, value)
    }

    private fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
        writeBytesField(out, fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, value: ByteArray) {
        writeVarint(out, (fieldNumber shl 3) or 2)
        writeVarint(out, value.size)
        out.write(value)
    }

    private fun writeVarint(out: ByteArrayOutputStream, initialValue: Int) {
        var value = initialValue
        while ((value and 0x7F.inv()) != 0) {
            out.write((value and 0x7F) or 0x80)
            value = value ushr 7
        }
        out.write(value and 0x7F)
    }

    private fun readVarint(bytes: ByteArray, startIndex: Int): Pair<Int, Int> {
        var result = 0
        var shift = 0
        var index = startIndex
        while (index < bytes.size && shift < 32) {
            val b = bytes[index].toInt() and 0xFF
            index++
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) {
                return result to index
            }
            shift += 7
        }
        throw IllegalStateException("Malformed protobuf varint")
    }
}
