package app.aerion.ble

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Xiaomi V1 BLE packet framing/deframing codec.
 * Ported from Gadgetbridge XiaomiCharacteristicV1.java (AGPL-3.0).
 */
object XiaomiPacketV1 {
    val PAYLOAD_ACK = byteArrayOf(0, 0, 3, 0)
    val PAYLOAD_CHUNK_START_ACK = byteArrayOf(0, 0, 1, 1)
    val PAYLOAD_CHUNK_END_ACK = byteArrayOf(0, 0, 1, 0)

    const val TYPE_CHUNK_START: Byte = 0
    const val TYPE_CHUNK_ACK: Byte = 1
    const val TYPE_SINGLE_CMD: Byte = 2
    const val TYPE_ACK: Byte = 3

    sealed interface IncomingFrame {
        data class SingleCommand(val encrypted: Boolean, val payload: ByteArray) : IncomingFrame
        data class ChunkStart(val encrypted: Boolean, val numChunks: Int) : IncomingFrame
        data class ChunkData(val index: Int, val data: ByteArray) : IncomingFrame
        data class ChunkAck(val subtype: Byte) : IncomingFrame
        data class Ack(val status: Byte) : IncomingFrame
        data class Unknown(val raw: ByteArray) : IncomingFrame
    }

    fun encodeSingleCommand(
        payload: ByteArray,
        encrypted: Boolean,
        sequence: Int = 0
    ): ByteArray {
        val headerSize = if (encrypted) 6 else 4
        val buf = ByteBuffer.allocate(headerSize + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0) // chunk id 0 = control / single frame
        buf.put(TYPE_SINGLE_CMD)
        buf.put(if (encrypted) 1 else 2)
        if (encrypted) {
            buf.putShort(sequence.toShort())
        }
        buf.put(payload)
        return buf.array()
    }

    fun parseIncoming(raw: ByteArray): IncomingFrame {
        if (raw.size < 3) return IncomingFrame.Unknown(raw)
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val chunkId = buf.short.toInt() and 0xFFFF
        if (chunkId != 0) {
            val data = ByteArray(buf.remaining())
            buf.get(data)
            return IncomingFrame.ChunkData(index = chunkId, data = data)
        }

        val type = buf.get()
        return when (type) {
            TYPE_CHUNK_START -> {
                if (buf.remaining() < 3) return IncomingFrame.Unknown(raw)
                val enc = buf.get() == 1.toByte()
                val numChunks = buf.short.toInt() and 0xFFFF
                IncomingFrame.ChunkStart(encrypted = enc, numChunks = numChunks)
            }
            TYPE_CHUNK_ACK -> {
                if (buf.remaining() < 1) return IncomingFrame.Unknown(raw)
                IncomingFrame.ChunkAck(subtype = buf.get())
            }
            TYPE_SINGLE_CMD -> {
                if (buf.remaining() < 1) return IncomingFrame.Unknown(raw)
                val enc = buf.get() == 1.toByte()
                val payload = ByteArray(buf.remaining())
                buf.get(payload)
                IncomingFrame.SingleCommand(encrypted = enc, payload = payload)
            }
            TYPE_ACK -> {
                if (buf.remaining() < 1) return IncomingFrame.Unknown(raw)
                IncomingFrame.Ack(status = buf.get())
            }
            else -> IncomingFrame.Unknown(raw)
        }
    }

    /** Tracks incoming multi-chunk transfers and reassembles payloads in index order. */
    class ChunkAssembler {
        private var expectedChunks = 0
        private var isEncrypted = false
        private val chunks = mutableMapOf<Int, ByteArray>()

        fun start(numChunks: Int, encrypted: Boolean) {
            expectedChunks = numChunks
            isEncrypted = encrypted
            chunks.clear()
        }

        /** Returns Pair(encrypted, payload) once all expected chunks arrive, otherwise null. */
        fun addChunk(index: Int, data: ByteArray): Pair<Boolean, ByteArray>? {
            if (expectedChunks <= 0 || index !in 1..expectedChunks) return null
            chunks[index] = data
            if (chunks.size < expectedChunks) return null

            val out = ByteArrayOutputStream()
            for (i in 1..expectedChunks) {
                val part = chunks[i] ?: return null
                out.write(part)
            }
            val result = isEncrypted to out.toByteArray()
            reset()
            return result
        }

        fun reset() {
            expectedChunks = 0
            chunks.clear()
        }
    }
}
