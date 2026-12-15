package app.aerion

import app.aerion.ble.XiaomiPacketV1
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaomiPacketV1Test {
    @Test
    fun singlePlainCommand_encodeAndParse() {
        val payload = byteArrayOf(0x08, 0x01, 0x10, 0x1A)
        val encoded = XiaomiPacketV1.encodeSingleCommand(payload, encrypted = false)
        assertArrayEquals(byteArrayOf(0, 0, 2, 2, 0x08, 0x01, 0x10, 0x1A), encoded)

        val parsed = XiaomiPacketV1.parseIncoming(encoded) as XiaomiPacketV1.IncomingFrame.SingleCommand
        assertTrue(!parsed.encrypted)
        assertArrayEquals(payload, parsed.payload)
    }

    @Test
    fun singleEncryptedCommand_encodeIncludesSequence() {
        val payload = byteArrayOf(0xAA.toByte(), 0xBB.toByte())
        val encoded = XiaomiPacketV1.encodeSingleCommand(payload, encrypted = true, sequence = 3)
        // [0, 0, 2, 1, 3, 0, AA, BB]
        assertArrayEquals(byteArrayOf(0, 0, 2, 1, 3, 0, 0xAA.toByte(), 0xBB.toByte()), encoded)
    }

    @Test
    fun chunkAssembler_reassemblesOutOfOrder() {
        val assembler = XiaomiPacketV1.ChunkAssembler()
        assembler.start(numChunks = 2, encrypted = true)

        assertNull(assembler.addChunk(2, byteArrayOf(3, 4)))
        val completed = assembler.addChunk(1, byteArrayOf(1, 2))
        assertNotNull(completed)
        assertEquals(true, completed!!.first)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), completed.second)
    }
}
