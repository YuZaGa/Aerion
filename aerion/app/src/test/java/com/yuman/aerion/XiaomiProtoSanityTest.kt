package com.yuman.aerion

import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto
import org.junit.Assert.assertEquals
import org.junit.Test

class XiaomiProtoSanityTest {
    @Test
    fun realtimeStatsStartCommand_roundTrips() {
        val cmd = XiaomiProto.Command.newBuilder()
            .setType(8)
            .setSubtype(45) // CMD_REALTIME_STATS_START
            .build()

        val decoded = XiaomiProto.Command.parseFrom(cmd.toByteArray())
        assertEquals(8, decoded.type)
        assertEquals(45, decoded.subtype)
    }
}
