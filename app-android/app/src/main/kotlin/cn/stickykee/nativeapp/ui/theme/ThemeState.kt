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

/** 主题持久化键（与 Web 端 user_prefs.theme 对齐）。 */
const val THEME_KEY = "theme"

/**
 * 主题状态：从本地存储读取，设置页修改后立即生效并持久化。
 * 用快照状态持有，保证整 app（含登录页与外壳背景）同步刷新。
 */
class ThemeState(private val kv: KeyValueStore) {
    var config: ThemeConfig by mutableStateOf(ThemeConfig())
        private set

    suspend fun load() {
        val raw = kv.getString(THEME_KEY) ?: return
        runCatching { stickyJson.decodeFromString(ThemeConfig.serializer(), raw) }
            .onSuccess { config = it }
    }

    suspend fun save(next: ThemeConfig) {
        config = next
        kv.putString(THEME_KEY, stickyJson.encodeToString(ThemeConfig.serializer(), next))
    }
}

@Composable
fun rememberThemeState(kv: KeyValueStore): ThemeState {
    val state = remember(kv) { ThemeState(kv) }
    LaunchedEffect(state) { state.load() }
    return state
}
