package cn.stickykee.nativeapp.ui.launcher

import android.content.Context
import java.time.LocalDate

/**
 * 离线农历 / 黄历数据（由 scripts/gen-almanac-asset.js 基于 lunar-javascript 生成）。
 *
 * 资源 almanac.bin 覆盖 1901-01-01 ~ 2101-12-31：文件头 + 去重字符串池 + 每日 37 字节定长记录，
 * 初始化时整体读入内存，按公历日期 epochDay 直接索引、按需构造 [AlmanacDay]，不做逐日对象常驻。
 */
internal object AlmanacTables {
    val MONTH_CN = listOf("", "正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
    val DAY_CN = listOf(
        "", "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十",
    )
    val WEEK_CN = listOf("日", "一", "二", "三", "四", "五", "六")
    val SHENGXIAO = listOf("鼠", "牛", "虎", "兔", "龙", "蛇", "马", "羊", "猴", "鸡", "狗", "猪")
    private val GAN = listOf("甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸")
    private val ZHI = listOf("子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥")
    val JIAZI: List<String> = List(60) { GAN[it % 10] + ZHI[it % 12] }
}

internal data class AlmanacDay(
    /** 农历月（负数为闰月）。 */
    val lunarMonth: Int,
    /** 农历日 1..30。 */
    val lunarDay: Int,
    val solarTerm: String,
    val festivalCell: String,
    val festivalDetail: String,
    val yearGanZhi: String,
    val monthGanZhi: String,
    val dayGanZhi: String,
    val shengXiao: String,
    val wuXing: String,
    val chongSha: String,
    val xiu: String,
    val xiuLuck: String,
    val positionXi: String,
    val positionCai: String,
    val positionFu: String,
    val yi: String,
    val ji: String,
    val jiShen: String,
    val xiongSha: String,
    val pengZu: String,
    val nineStar: String,
) {
    val lunarMonthCn: String get() = AlmanacTables.MONTH_CN.getOrElse(kotlin.math.abs(lunarMonth)) { "" }
    val lunarDayCn: String get() = AlmanacTables.DAY_CN.getOrElse(lunarDay) { "" }
    val lunarMonthText: String get() = (if (lunarMonth < 0) "闰" else "") + lunarMonthCn + "月"
    val lunarFull: String get() = lunarMonthText + lunarDayCn
    val ganzhiLine: String get() = "${yearGanZhi}年 ${monthGanZhi}月 ${dayGanZhi}日"
    val xiuLine: String get() = if (xiu.isBlank()) "" else xiu + xiuLuck
}

internal class AlmanacData(bytes: ByteArray) {
    val startEpochDay: Int
    val dayCount: Int
    val endEpochDay: Int
    private val pool: Array<String>
    private val records: ByteArray

    init {
        require(bytes.size >= 16) { "almanac.bin too small" }
        require(bytes[0] == 'S'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 'A'.code.toByte() && bytes[3] == '1'.code.toByte()) { "bad almanac magic" }
        startEpochDay = readI32(bytes, 4)
        dayCount = readI32(bytes, 8)
        endEpochDay = startEpochDay + dayCount - 1
        val poolCount = readI32(bytes, 12)
        var off = 16
        val arr = arrayOfNulls<String>(poolCount)
        for (i in 0 until poolCount) {
            val len = u16(bytes, off)
            off += 2
            arr[i] = String(bytes, off, len, Charsets.UTF_8)
            off += len
        }
        @Suppress("UNCHECKED_CAST")
        pool = arr as Array<String>
        val size = dayCount * RECORD_SIZE
        require(off + size <= bytes.size) { "almanac.bin truncated" }
        records = bytes.copyOfRange(off, off + size)
    }

    val minDate: LocalDate get() = LocalDate.ofEpochDay(startEpochDay.toLong())
    val maxDate: LocalDate get() = LocalDate.ofEpochDay(endEpochDay.toLong())

    fun contains(date: LocalDate): Boolean {
        val d = date.toEpochDay()
        return d >= startEpochDay && d <= endEpochDay
    }

    fun day(date: LocalDate): AlmanacDay? {
        val idx = date.toEpochDay() - startEpochDay
        if (idx < 0 || idx >= dayCount) return null
        val o = (idx.toInt()) * RECORD_SIZE
        val yGz = records[o + 8].toInt() and 0xFF
        val mGz = records[o + 9].toInt() and 0xFF
        val dGz = records[o + 10].toInt() and 0xFF
        val sx = records[o + 11].toInt() and 0xFF
        val luckId = records[o + 18].toInt() and 0xFF
        return AlmanacDay(
            lunarMonth = records[o].toInt(),
            lunarDay = records[o + 1].toInt() and 0xFF,
            solarTerm = str(u16(records, o + 2)),
            festivalCell = str(u16(records, o + 4)),
            festivalDetail = str(u16(records, o + 6)),
            yearGanZhi = AlmanacTables.JIAZI.getOrElse(yGz) { "" },
            monthGanZhi = AlmanacTables.JIAZI.getOrElse(mGz) { "" },
            dayGanZhi = AlmanacTables.JIAZI.getOrElse(dGz) { "" },
            shengXiao = AlmanacTables.SHENGXIAO.getOrElse(sx) { "" },
            wuXing = str(u16(records, o + 12)),
            chongSha = str(u16(records, o + 14)),
            xiu = str(u16(records, o + 16)),
            xiuLuck = str(luckId),
            positionXi = str(u16(records, o + 19)),
            positionCai = str(u16(records, o + 21)),
            positionFu = str(u16(records, o + 23)),
            yi = str(u16(records, o + 25)),
            ji = str(u16(records, o + 27)),
            jiShen = str(u16(records, o + 29)),
            xiongSha = str(u16(records, o + 31)),
            pengZu = str(u16(records, o + 33)),
            nineStar = str(u16(records, o + 35)),
        )
    }

    private fun str(id: Int): String =
        if (id == 0xFFFF || id < 0 || id >= pool.size) "" else pool[id]

    companion object {
        const val RECORD_SIZE = 37

        private fun readI32(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or
                ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or
                ((b[off + 3].toInt() and 0xFF) shl 24)

        private fun u16(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    }
}

internal object AlmanacStore {
    @Volatile
    private var cached: AlmanacData? = null

    fun get(context: Context): AlmanacData? {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val data = runCatching {
                context.applicationContext.assets.open("almanac.bin").use { AlmanacData(it.readBytes()) }
            }.getOrNull()
            if (data != null) cached = data
            return data
        }
    }
}