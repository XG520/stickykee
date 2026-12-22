package cn.stickykee.nativeapp.band.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BandWorkoutProtocolTest {

    @Test
    fun openReplyCommandEncodesGadgetbridgeCompatibleFields() {
        val noPermission = MiBandWorkoutProtocol.openReplyCommand(
            MiBandWorkoutProtocol.REPLY_NO_PERMISSION,
        )
        val root = requireNotNull(PbReader.parse(noPermission))
        assertEquals(8L, root.varint(1))
        assertEquals(30L, root.varint(2))
        val health = requireNotNull(root.message(10))
        val reply = requireNotNull(health.message(26))
        assertEquals(3L, reply.varint(1))
        assertEquals(2L, reply.varint(2))
        assertEquals(10L, reply.varint(3))

        val ready = MiBandWorkoutProtocol.openReplyCommand(
            unknown1 = MiBandWorkoutProtocol.REPLY_OK,
            unknown2 = MiBandWorkoutProtocol.REPLY_UNKNOWN2,
            unknown3 = MiBandWorkoutProtocol.REPLY_UNKNOWN3_READY,
        )
        val readyReply = requireNotNull(
            requireNotNull(PbReader.parse(ready)).message(10)?.message(26),
        )
        assertEquals(0L, readyReply.varint(1))
        assertEquals(2L, readyReply.varint(2))
        assertEquals(2L, readyReply.varint(3))
    }

    @Test
    fun workoutLocationCommandEncodesOfficialFieldNumbersAndTypes() {
        val point = BandWorkoutLocationPoint(
            timestampSec = 1_700_000_000L,
            latitude = 30.5728,
            longitude = 104.0668,
            altitude = 500.5,
            speed = 3.25f,
            bearing = 120.5f,
            horizontalAccuracy = 8.5f,
            verticalAccuracy = 12.25f,
            unknown1 = 2,
        )
        val command = MiBandWorkoutProtocol.locationCommand(point)
        val root = requireNotNull(PbReader.parse(command))
        assertEquals(8L, root.varint(1))
        assertEquals(48L, root.varint(2))

        val health = requireNotNull(root.message(10))
        val location = requireNotNull(health.message(40))
        assertEquals(2L, location.varint(1))
        assertEquals(1_700_000_000L, location.varint(2))
        assertEquals(104.0668, requireNotNull(location.double(3)), 0.0)
        assertEquals(30.5728, requireNotNull(location.double(4)), 0.0)
        assertEquals(500.5, requireNotNull(location.double(5)), 0.0)
        assertEquals(3.25f, requireNotNull(location.float(6)), 0.0f)
        assertEquals(120.5f, requireNotNull(location.float(7)), 0.0f)
        assertEquals(8.5f, requireNotNull(location.float(8)), 0.0f)
        assertEquals(12.25f, requireNotNull(location.float(9)), 0.0f)
    }

    @Test
    fun workoutLocationOmitsOptionalAccuracyWhenAbsent() {
        val command = MiBandWorkoutProtocol.locationCommand(
            BandWorkoutLocationPoint(
                timestampSec = 1_700_000_001L,
                latitude = -33.8688,
                longitude = -151.2093,
                altitude = 0.0,
                speed = 0f,
                bearing = 0f,
                horizontalAccuracy = null,
                verticalAccuracy = null,
            ),
        )
        val health = requireNotNull(PbReader.parse(command)?.message(10))
        val location = requireNotNull(health.message(40))
        assertEquals(-151.2093, requireNotNull(location.double(3)), 0.0)
        assertEquals(-33.8688, requireNotNull(location.double(4)), 0.0)
        assertNull(location.float(8))
        assertNull(location.float(9))
    }
}
