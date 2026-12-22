package cn.stickykee.nativeapp.band.protocol

import cn.stickykee.nativeapp.common.weather.BandWeatherFormatter
import cn.stickykee.nativeapp.common.weather.WeatherRetryPolicy
import cn.stickykee.nativeapp.ui.weather.WeatherApi
import cn.stickykee.nativeapp.ui.weather.WeatherSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class BandWeatherProtocolTest {

    private val shanghai: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun shanghaiMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(shanghai).apply {
            clear()
            set(year, month, day, hour, minute, 0)
        }.timeInMillis

    private fun sint(reader: PbReader?, field: Int): Int {
        val raw = requireNotNull(reader?.varint(field)) { "missing sint field $field" }
        return (((raw shr 1) xor -(raw and 1L)).toInt())
    }

    private fun samplePayload() = BandWeatherFormatter.normalize(
        place = "成都",
        temperatureC = 18.6,
        humidity = 62,
        windSpeedMs = 4.2,
        windDirection = 135.0,
        wmoCode = 3,
        tempMax = 21.2,
        tempMin = 12.4,
        sunrise = "2026-12-22T07:52",
        sunset = "2026-12-22T18:03",
        pressureHpa = 1013.2,
    )

    @Test
    fun buildCommandsMatchesOfficialGadgetbridgeSequenceAndFields() {
        val now = shanghaiMillis(2026, Calendar.DECEMBER, 22, 10, 30)
        val payload = samplePayload()
        val commands = MiBandWeatherCodec.buildCommands(payload, now, shanghai)

        assertEquals(
            listOf(
                MiBandWeatherCodec.SUBTYPE_SET_PREFS,
                MiBandWeatherCodec.SUBTYPE_ADD_LOCATION,
                MiBandWeatherCodec.SUBTYPE_SET_LOCATIONS,
                MiBandWeatherCodec.SUBTYPE_CURRENT,
                MiBandWeatherCodec.SUBTYPE_DAILY_FORECAST,
            ),
            commands.map { it.subtype },
        )

        val parsed = commands.map { cmd ->
            val root = requireNotNull(PbReader.parse(cmd.bytes))
            assertEquals(MiBandWeatherCodec.TYPE_WEATHER.toLong(), root.varint(1))
            assertEquals(cmd.subtype.toLong(), root.varint(2))
            requireNotNull(root.message(12))
        }

        // 10/10 摄氏度
        val prefs = requireNotNull(parsed[0].message(6))
        assertEquals(1L, prefs.varint(1))

        // 10/7 添加位置
        val addLocation = requireNotNull(parsed[1].message(5))
        assertEquals(payload.locationKey, addLocation.string(1))
        assertEquals("成都", addLocation.string(2))

        // 10/6 位置列表
        val locations = requireNotNull(parsed[2].message(4))
        val listed = locations.messages(1).single()
        assertEquals(payload.locationKey, listed.string(1))
        assertEquals("成都", listed.string(2))

        // 10/0 仅 current
        assertNotNull(parsed[3].message(1))
        assertNull(parsed[3].message(2))
        val current = requireNotNull(parsed[3].message(1))
        val meta = requireNotNull(current.message(1))
        assertEquals("2026-12-22T10:30:00+08:00", meta.string(1))
        assertEquals("", meta.string(2))
        assertEquals("成都", meta.string(3))
        assertEquals(payload.locationKey, meta.string(4))
        assertEquals(1L, meta.varint(5))
        assertEquals(2L, current.varint(2))
        assertEquals("℃", current.message(3)?.string(1))
        assertEquals(19, sint(current.message(3), 2))
        assertEquals("%", current.message(4)?.string(1))
        assertEquals(62, sint(current.message(4), 2))
        assertEquals("3", current.message(5)?.string(1))
        assertEquals(135, sint(current.message(5), 2))
        assertEquals("", current.message(6)?.string(1))
        assertEquals(0, sint(current.message(6), 2))
        assertEquals("Unknown", current.message(7)?.string(1))
        assertEquals(0, sint(current.message(7), 2))
        assertNotNull(current.message(8))

        // pressure = hPa * 100 (fixed32 float)
        val currentBytes = requireNotNull(parsed[3].bytes(1))
        val expectedBits = java.lang.Float.floatToRawIntBits(1013 * 100f)
        val expectedFloat = byteArrayOf(
            (expectedBits and 0xFF).toByte(),
            ((expectedBits ushr 8) and 0xFF).toByte(),
            ((expectedBits ushr 16) and 0xFF).toByte(),
            ((expectedBits ushr 24) and 0xFF).toByte(),
        )
        assertTrue("pressure field 9 fixed32 缺失", containsFieldNineFloat(currentBytes, expectedFloat))

        // 10/1 仅 forecast
        assertNull(parsed[4].message(1))
        val forecast = requireNotNull(parsed[4].message(2))
        val forecastMeta = requireNotNull(forecast.message(1))
        assertEquals("2026-12-22T10:30:00+08:00", forecastMeta.string(1))
        assertEquals(payload.locationKey, forecastMeta.string(4))
        val entry = requireNotNull(forecast.message(2)).messages(1).single()
        assertEquals("Unknown", entry.message(1)?.string(1))
        val conditionRange = requireNotNull(entry.message(2))
        assertEquals(2, sint(conditionRange, 1))
        assertEquals(2, sint(conditionRange, 2))
        val tempRange = requireNotNull(entry.message(3))
        assertEquals(12, sint(tempRange, 1))
        assertEquals(21, sint(tempRange, 2))
        assertEquals("℃", entry.string(4))
        val sun = requireNotNull(entry.message(5))
        assertEquals("2026-12-22T07:52:00+08:00", sun.string(1))
        assertEquals("2026-12-22T18:03:00+08:00", sun.string(2))
    }

    @Test
    fun isoTimeFormattingHandlesInvalidAndNegativeOffsets() {
        val now = shanghaiMillis(2026, Calendar.DECEMBER, 22, 10, 30)
        assertEquals(
            "2026-12-22T10:30:00+08:00",
            MiBandWeatherCodec.isoWithColon(now, shanghai),
        )
        assertEquals("", MiBandWeatherCodec.isoTimeToday("25:99", now, shanghai))
        assertEquals("", MiBandWeatherCodec.isoTimeToday("bad", now, shanghai))
        assertEquals("", MiBandWeatherCodec.isoTimeToday("", now, shanghai))

        val newYork = TimeZone.getTimeZone("America/New_York")
        val winter = shanghaiMillis(2026, Calendar.DECEMBER, 22, 20, 0) // 纽约 07:00
        val iso = MiBandWeatherCodec.isoTimeToday("07:00", winter, newYork)
        assertTrue(iso, iso.matches(Regex("^2026-12-22T07:00:00-05:00$")))
        assertTrue(
            MiBandWeatherCodec.isoWithColon(winter, newYork)
                .matches(Regex("^2026-12-22T07:00:00-05:00$")),
        )
    }

    @Test
    fun offlineSessionDoesNotSendWeather() {
        val writes = ArrayList<ByteArray>()
        val transport = object : BandRawTransport {
            override val kind = BandChannelKind.SPP_V1
            override val maxWriteSize = 20
            override fun sendBytes(data: ByteArray, channel: BandV1Channel) {
                writes.add(data)
            }
        }
        val session = MiBandSession(ByteArray(16) { 1 }, transport, NoopListener)
        assertFalse(session.isSessionReady())
        assertFalse("未认证时应拒绝推送", session.syncWeather(samplePayload()))
        assertTrue("离线时不得写入传输层", writes.isEmpty())

        session.close()
        assertFalse("已关闭会话应拒绝推送", session.syncWeather(samplePayload()))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun retryPolicyRecoversFromTransientNetworkFailures() = runBlocking {
        var calls = 0
        val failures = ArrayList<Int>()
        val result = WeatherRetryPolicy(maxRetries = 2, baseDelayMs = 1L).run(
            onFailure = { attempt, _ -> failures.add(attempt) },
        ) {
            calls++
            if (calls < 3) throw IllegalStateException("network timeout")
            "weather-ok"
        }
        assertTrue(result.isSuccess)
        assertEquals("weather-ok", result.getOrNull())
        assertEquals(3, calls)
        assertEquals(listOf(1, 2), failures)
        assertEquals(listOf(1L, 2L), (0..1).map { WeatherRetryPolicy(2, 1L).delayForRetry(it) })
    }

    @Test
    fun retryPolicyStopsAfterMaxAttempts() = runBlocking {
        var calls = 0
        val result = WeatherRetryPolicy(maxRetries = 2, baseDelayMs = 1L).run {
            calls++
            throw IllegalStateException("HTTP 503")
        }
        assertTrue(result.isFailure)
        assertEquals(3, calls)
        assertEquals("HTTP 503", result.exceptionOrNull()?.message)
    }

    @Test
    fun retryPolicyDoesNotRetryCancellation() = runBlocking {
        var calls = 0
        var cancelled = false
        try {
            WeatherRetryPolicy(maxRetries = 2, baseDelayMs = 1L).run {
                calls++
                throw CancellationException("cancelled")
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(1, calls)
    }

    @Test
    fun parseForecastParsesValidOpenMeteoPayload() {
        val raw = """
            {
              "latitude": 30.65, "longitude": 104.06, "timezone": "Asia/Shanghai",
              "current": {
                "temperature_2m": 18.6, "apparent_temperature": 17.4,
                "relative_humidity_2m": 62, "rain": 0.0, "showers": 0.0, "snowfall": 0.0,
                "precipitation": 0.0, "weather_code": 3, "cloud_cover": 85,
                "wind_speed_10m": 4.2, "wind_direction_10m": 135, "wind_gusts_10m": 8.1,
                "visibility": 12000, "is_day": 1, "pressure_msl": 1013.2
              },
              "daily": {
                "temperature_2m_max": [21.2], "temperature_2m_min": [12.4],
                "sunrise": ["2026-12-22T07:52"], "sunset": ["2026-12-22T18:03"]
              }
            }
        """.trimIndent()
        val snap = WeatherApi.parseForecast(raw, 30.65, 104.06, "成都", 1234L)
        assertNotNull(snap)
        assertEquals(18.6, snap!!.temperature, 0.0001)
        assertEquals(62, snap.humidity)
        assertEquals(3, snap.weatherCode)
        assertEquals(21.2, snap.tempMax, 0.0001)
        assertEquals(12.4, snap.tempMin, 0.0001)
        assertEquals("2026-12-22T07:52", snap.sunrise)
        assertEquals("2026-12-22T18:03", snap.sunset)
        assertEquals(1013.2, snap.pressureMsl, 0.0001)
        assertEquals(1234L, snap.updatedAtMillis)
        assertEquals("成都", snap.placeName)
    }

    @Test
    fun parseForecastToleratesMissingOrMalformedData() {
        assertNull(WeatherApi.parseForecast("{not-json", 1.0, 2.0, ""))
        assertNull(WeatherApi.parseForecast("""{"daily":{}}""", 1.0, 2.0, ""))
        assertNull(WeatherApi.parseForecast("""{"current":null}""", 1.0, 2.0, ""))

        val minimal = WeatherApi.parseForecast("""{"current":{"temperature_2m":20.5}}""", 1.0, 2.0, "")
        assertNotNull(minimal)
        assertEquals(20.5, minimal!!.temperature, 0.0001)
        assertEquals(0, minimal.humidity)
        assertEquals("auto", minimal.timezone)
        assertEquals(0.0, minimal.tempMax, 0.0001)
        assertEquals(0.0, minimal.pressureMsl, 0.0001)
        assertTrue(minimal.isDay)

        // 非法数字类型不应抛异常
        val weird = WeatherApi.parseForecast(
            """{"current":{"temperature_2m":"NaN","relative_humidity_2m":null},"daily":{"temperature_2m_max":["x"]}}""",
            1.0, 2.0, "",
        )
        assertNotNull(weird)
        assertEquals(0.0, weird!!.temperature, 0.0001)
        assertEquals(0, weird.humidity)
        assertEquals(0.0, weird.tempMax, 0.0001)
    }

    @Test
    fun snapshotJsonRoundTripKeepsPressureAndRejectsCorruption() {
        val snap = WeatherSnapshot(
            temperature = 18.6,
            apparentTemperature = 17.4,
            humidity = 62,
            rain = 0.0,
            showers = 0.0,
            snowfall = 0.0,
            precipitation = 0.0,
            cloudCover = 85.0,
            windSpeed = 4.2,
            windDirection = 135.0,
            windGusts = 8.1,
            visibility = 12000.0,
            weatherCode = 3,
            isDay = true,
            tempMax = 21.2,
            tempMin = 12.4,
            sunrise = "2026-12-22T07:52",
            sunset = "2026-12-22T18:03",
            timezone = "Asia/Shanghai",
            latitude = 30.65,
            longitude = 104.06,
            placeName = "成都",
            updatedAtMillis = 1234L,
            pressureMsl = 1013.2,
        )
        val restored = WeatherSnapshot.fromJson(snap.toJson())
        assertEquals(snap, restored)
        assertNull(WeatherSnapshot.fromJson("not json"))
        assertNull(WeatherSnapshot.fromJson(""))
        assertNull(WeatherSnapshot.fromJson("[1,2,3]"))
    }

    private fun containsFieldNineFloat(bytes: ByteArray, floatBytes: ByteArray): Boolean {
        for (i in 0..bytes.size - floatBytes.size - 1) {
            if ((bytes[i].toInt() and 0xFF) == 0x4D && bytes.copyOfRange(i + 1, i + 5).contentEquals(floatBytes)) {
                return true
            }
        }
        return false
    }

    private object NoopListener : MiBandSession.Listener {
        override fun onLog(line: String) {}
        override fun onAuthResult(ok: Boolean, message: String) {}
        override fun onBattery(battery: BandBattery) {}
        override fun onDeviceInfo(info: BandDeviceInfo) {}
        override fun onDeviceState(state: BandDeviceState) {}
        override fun onLiveStats(stats: BandLiveStats) {}
        override fun onWatchfaces(watchfaces: List<BandWatchface>) {}
        override fun onWorkoutTypes(types: List<BandWorkoutType>) {}
        override fun onWorkoutStatus(status: BandWorkoutStatus) {}
        override fun onActivityData(data: BandActivityData) {}
        override fun onWatchfaceInstallProgress(percent: Int) {}
        override fun onWatchfaceInstallFinished(success: Boolean, message: String) {}
        override fun onFindPhone(start: Boolean) {}
    }
}