package cn.stickykee.nativeapp.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkHero
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkRowValue
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 设置主页（柔光层 v2）：页头大标题 + 胶囊搜索框 + 分组卡列表。
 * 分组卡只用间距分隔行、不画分割线；每行的图标底色按主题强调色调和，
 * 因此换主题（含图标色）时整页色调一起变。功能入口与二级页保持一一对应。
 */
@Composable
fun SettingsScreen(
    ctx: SettingsContext,
    onOpenSection: (String) -> Unit = {},
    // 滚动位置由外层（ShellScreen）持有：进二级页再返回时停在原处，不再跳回页首
    scrollState: ScrollState = rememberScrollState(),
) {
    val p = LocalPalette.current
    var query by remember { mutableStateOf("") }
    val connectionStatusColor = connectionColor(ctx.wsStatus, p)

    // HA Token 状态摘要：进设置页时异步读取一次（与二级页详情同源）
    var keysValue by remember { mutableStateOf("检查中…") }
    LaunchedEffect(ctx.apiClient) {
        runCatching { PrefsApi(ctx.apiClient).all() }
            .onSuccess { prefs ->
                val raw = (prefs["ha_token_configured"] as? JsonPrimitive)?.content
                keysValue = if (raw == "true") "HA Token 已配置" else "HA Token 未配置"
            }
            .onFailure { keysValue = "不可用" }
    }

    val agentPref by AssistantPrefs.agent.collectAsState()

    // 微信通知配置摘要：仅管理员可见的那一行，进页面时读一次（与二级页同源）
    var wechatValue by remember { mutableStateOf("") }
    LaunchedEffect(ctx.apiClient, ctx.session.isAdmin) {
        if (!ctx.session.isAdmin) return@LaunchedEffect
        runCatching { ctx.apiClient.getJson("wechat/config") }
            .onSuccess { el ->
                val configured = ((el as? JsonObject)?.get("configured") as? JsonPrimitive)
                    ?.booleanOrNull ?: false
                wechatValue = if (configured) "已配置" else "未配置"
            }
            .onFailure { wechatValue = "不可用" }
    }

    // 通知渠道摘要：已启用的渠道数量（仅管理员可见的那一行）
    var notifyChannelsValue by remember { mutableStateOf("") }
    LaunchedEffect(ctx.apiClient, ctx.session.isAdmin) {
        if (!ctx.session.isAdmin) return@LaunchedEffect
        runCatching { ctx.apiClient.getJson("notify/config") }
            .onSuccess { el ->
                val n = ((el as? JsonObject)?.get("enabled_channels") as? JsonArray)?.size ?: 0
                notifyChannelsValue = if (n > 0) "已启用 $n 个" else "未启用"
            }
            .onFailure { notifyChannelsValue = "不可用" }
    }

    val groups = settingGroups(
        accountValue = ctx.session.username,
        devicesValue = "${ctx.instances.size} 个实例",
        keysValue = keysValue,
        serverValue = ctx.serverUrl.substringAfter("://").let { if (it.isNotBlank()) it else ctx.serverUrl },
        connectionValue = wsStatusText(ctx.wsStatus),
        syncValue = syncStatusText(ctx.syncState.status),
        appearanceValue = when (ctx.theme.config.mode) {
            "dark" -> "深色"; "system" -> "跟随系统"; else -> "浅色"
        },
        layoutValue = ctx.theme.config.gridPreset.replace("x", "×"),
        themeStoreValue = friendlyThemeName(ctx.theme.store.state.appliedId),
        weatherThemeValue = cn.stickykee.nativeapp.ui.weather.WeatherThemeRuntime.summary,
        miBandValue = cn.stickykee.nativeapp.band.MiBandRuntime.summary(LocalContext.current),
        autoValue = "支付通知入账",
        notifyValue = if (NativePrefs.isImDnd(LocalContext.current)) "免打扰开" else "免打扰关",
        assistantValue = friendlyAgentName(agentPref),
        aboutValue = cn.stickykee.nativeapp.service.UpdateChecker.appVersion(LocalContext.current),
        wechatValue = wechatValue,
        notifyChannelsValue = notifyChannelsValue,
        showUsers = ctx.session.isAdmin,
        showWechat = ctx.session.isAdmin,
        showNotifyChannels = ctx.session.isAdmin,
    ).let { filterGroups(it, query) }

    Scaffold(containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .verticalScroll(scrollState)
                .padding(bottom = 28.dp),
        ) {
            SkHero(title = "设置")

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Sk.pageH)
                    .padding(top = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SkSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索设置项",
                )

                if (groups.isEmpty()) {
                    SkEmpty(
                        title = "没有匹配的设置项",
                        hint = "换个关键词再试试",
                    )
                } else {
                    groups.forEach { group ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SkSectionLabel(text = group.title, count = "${group.entries.size}")
                            SkSurface(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) {
                                group.entries.forEach { entry ->
                                    val tone = if (entry.id == SettingIds.CONNECTION) {
                                        connectionStatusColor
                                    } else {
                                        // 图标色向主题强调色靠拢：保留各入口的色相区分，又跟着主题走
                                        Sk.mix(p.accent, entry.glyph.color, 0.45f)
                                    }
                                    SkRow(
                                        title = entry.title,
                                        sub = entry.sub,
                                        icon = entry.glyph.icon,
                                        tone = tone,
                                        onClick = { onOpenSection(entry.id) },
                                        showChevron = true,
                                        trailing = {
                                            if (!entry.value.isNullOrBlank()) {
                                                SkRowValue(
                                                    text = entry.value,
                                                    color = if (entry.id == SettingIds.CONNECTION) {
                                                        connectionStatusColor
                                                    } else {
                                                        p.textMid
                                                    },
                                                )
                                            }
                                        },
                                    )
                                    Spacer(Modifier.height(2.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 智能体 id（如 conversation.chao_ji_xiao_ai）转成可读名，避免长 id 挤爆行尾 */
private fun friendlyAgentName(raw: String): String {
    val id = raw.trim()
    if (id.isBlank()) return "自动选择"
    val known = mapOf(
        "conversation.chao_ji_xiao_ai" to "超级小爱",
    )
    known[id]?.let { return it }
    return id.substringAfterLast('.').substringAfterLast('/')
        .replace('_', ' ')
        .take(12)
}

private fun syncStatusText(status: String): String = when (status) {
    "running" -> "同步中"
    "ok" -> "完成"
    "error" -> "异常"
    "skip" -> "跳过"
    else -> "空闲"
}
