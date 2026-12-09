package cn.stickykee.nativeapp.common.model

import kotlinx.serialization.Serializable

/**
 * 外观主题偏好（持久化在本地 KeyValueStore 的 `theme` 键，与 Web 端 user_prefs.theme 对齐）。
 *
 *  - mode   : light | dark | system（system 跟随系统明暗）
 *  - accent : 强调色 key，见 ui/theme/ThemeAccents.kt
 *  - gridPreset : 首页排版预设 key（4x6 / 4x7 / 5x9，见 LauncherMetrics.GridPreset）
 */
@Serializable
data class ThemeConfig(
    val mode: String = "light",
    val accent: String = "amber",
    val gridPreset: String = "4x6",
)
