package cn.stickykee.nativeapp.band.protocol

/**
 * 手环运动 GPS 辅助协议（参考 Gadgetbridge XiaomiHealthService / xiaomi.proto 的公开实现）：
 *  - 手环发 WorkoutOpenWatch（type 8 / subtype 30，health field 25）请求手机定位辅助；
 *  - 手机回 WorkoutOpenReply（同 subtype，health field 26），取得手机 GPS 定值后回 0,2,2；
 *  - 运动开始后手机按约 1Hz 发送 WorkoutLocation（type 8 / subtype 48，health field 40）。
 */
data class BandWorkoutLocationPoint(
    val timestampSec: Long,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 0.0,
    val speed: Float = 0f,
    val bearing: Float = 0f,
    val horizontalAccuracy: Float? = null,
    val verticalAccuracy: Float? = null,
    val unknown1: Int = MiBandWorkoutProtocol.LOCATION_UNKNOWN1,
)

object MiBandWorkoutProtocol {
    const val TYPE_HEALTH = 8
    const val SUBTYPE_WORKOUT_OPEN = 30
    const val SUBTYPE_WORKOUT_LOCATION = 48

    /** 手机没有精确位置权限（Gadgetbridge 观察值：3 2 10）。 */
    const val REPLY_NO_PERMISSION = 3
    /** 手机只有使用期间权限、没有始终/后台定位权限（观察值：5 2 10）。 */
    const val REPLY_NO_BACKGROUND_PERMISSION = 5
    /** 手机 GPS 已取得定值，可提供定位辅助（观察值：0 2 2）。 */
    const val REPLY_OK = 0
    const val REPLY_UNKNOWN2 = 2
    const val REPLY_UNKNOWN3_NOT_READY = 10
    const val REPLY_UNKNOWN3_READY = 2
    const val LOCATION_UNKNOWN1 = 2

    /** 运动开启回执：type=8, subtype=30, health field 26 = WorkoutOpenReply。 */
    fun openReplyCommand(
        unknown1: Int,
        unknown2: Int = REPLY_UNKNOWN2,
        unknown3: Int = REPLY_UNKNOWN3_NOT_READY,
    ): ByteArray {
        val reply = PbWriter()
            .varint(1, unknown1)
            .varint(2, unknown2)
            .varint(3, unknown3)
        return PbWriter()
            .varint(1, TYPE_HEALTH)
            .varint(2, SUBTYPE_WORKOUT_OPEN)
            .message(10, PbWriter().message(26, reply))
            .toByteArray()
    }

    /** 运动位置上报：type=8, subtype=48, health field 40 = WorkoutLocation。 */
    fun locationCommand(point: BandWorkoutLocationPoint): ByteArray {
        val location = PbWriter()
            .varint(1, point.unknown1)
            .varint(2, point.timestampSec)
            .double(3, point.longitude)
            .double(4, point.latitude)
            .double(5, point.altitude)
            .float(6, point.speed)
            .float(7, point.bearing)
        point.horizontalAccuracy?.let { location.float(8, it) }
        point.verticalAccuracy?.let { location.float(9, it) }
        return PbWriter()
            .varint(1, TYPE_HEALTH)
            .varint(2, SUBTYPE_WORKOUT_LOCATION)
            .message(10, PbWriter().message(40, location))
            .toByteArray()
    }
}
