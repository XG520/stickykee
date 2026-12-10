package cn.stickykee.nativeapp.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cn.stickykee.nativeapp.common.model.ThemeConfig
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import cn.stickykee.nativeapp.common.theme.ThemeSpec
import cn.stickykee.nativeapp.common.theme.ThemeStore

const val THEME_KEY = "theme"

/**
 * 主题状态的唯一持有者：读取本地（`theme` 键）→ 提供 compositionLocal，
 * UI 层只经由本类修改主题，不直接访问存储。
 *
 * 主题系统（主题商店 / 自定义主题 / 主题包导入）挂在 [store] 上：
 * [applyTheme] 把主题包四个维度映射成生效配置并落盘，同时刷新 [ThemeRuntime]，
 * 所以切换主题后立即生效，不需要重启应用。
 */
class ThemeState(private val kv: KeyValueStore, val store: ThemeStore = ThemeStore(kv)) {

    var config: ThemeConfig by mutableStateOf(ThemeConfig())
        private set

    suspend fun load() {
        val raw = kv.getString(THEME_KEY)
        if (raw != null) {
            runCatching { stickyJson.decodeFromString(ThemeConfig.serializer(), raw) }
                .onSuccess { config = it }
        }
        store.load()
        ThemeRuntime.apply(config)
    }

    /** 应用主题包（主题商店一键应用 / 版本更新）：写版本记录 + 落盘 + 刷新运行时视图 */
    suspend fun applyTheme(spec: ThemeSpec): ThemeConfig {
        val next = store.apply(spec, config)
        save(next)
        return next
    }

    /** 应用远端下发的主题（手动同步时调用），与本地主题走同一条生效路径 */
    suspend fun applyRemote(json: String) {
        runCatching { stickyJson.decodeFromString(ThemeConfig.serializer(), json) }
            .onSuccess { save(it) }
    }

    suspend fun save(next: ThemeConfig) {
        config = next
        ThemeRuntime.apply(next)
        kv.putString(THEME_KEY, stickyJson.encodeToString(ThemeConfig.serializer(), next))
    }
}

@Composable
fun rememberThemeState(kv: KeyValueStore): ThemeState {
    val state = remember(kv) { ThemeState(kv) }
    LaunchedEffect(kv) { state.load() }
    return state
}
