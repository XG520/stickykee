package cn.stickykee.weathertheme.theme

/**
 * 天气大类：决定主题的视觉基调（云量、降水、雷电、雾、星空）。
 * 与 WMO 天气代码（Open-Meteo 的 weather_code）一一映射。
 */
enum class WeatherCondition(val label: String) {
    CLEAR("晴天"),
    PARTLY_CLOUDY("多云"),
    CLOUDY("阴天"),
    RAIN("雨天"),
    SNOW("雪天"),
    THUNDERSTORM("雷暴"),
    FOG("雾霾");

    companion object {
        /** WMO 4677 天气代码 → 主题大类。 */
        fun fromWmo(code: Int): WeatherCondition = when (code) {
            0 -> CLEAR
            1, 2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> THUNDERSTORM
            else -> CLEAR
        }

        /** WMO 代码的细分中文描述（用于界面文案）。 */
        fun detailLabel(code: Int): String = when (code) {
            0 -> "晴"
            1 -> "晴间多云"
            2 -> "多云"
            3 -> "阴"
            45, 48 -> "雾"
            51 -> "小毛毛雨"
            53 -> "毛毛雨"
            55 -> "大毛毛雨"
            56, 57 -> "冻毛毛雨"
            61 -> "小雨"
            63 -> "中雨"
            65 -> "大雨"
            66, 67 -> "冻雨"
            71 -> "小雪"
            73 -> "中雪"
            75 -> "大雪"
            77 -> "米雪"
            80 -> "阵雨"
            81 -> "强阵雨"
            82 -> "暴雨"
            85 -> "阵雪"
            86 -> "强阵雪"
            95 -> "雷阵雨"
            96, 99 -> "雷暴冰雹"
            else -> "未知天气"
        }
    }
}
