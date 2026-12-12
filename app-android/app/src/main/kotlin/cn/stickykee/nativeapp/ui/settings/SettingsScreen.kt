package cn.stickykee.nativeapp.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import cn.stickykee.nativeapp.common.api.PrefsApi
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.NativePrefs
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.SettingEntryRow
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.PagePadding
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 设置主页（小米 / HyperOS 设置风格）：
 * 顶部大标题「设置」+ 搜索框，主体为分组卡片列表，点击任一项进入对应二级详情页（分级钻取）。
 * 所有设置项功能都保留在二级页，主页只做入口与状态摘要。
 */
@Composable
fun SettingsScreen(
    ctx: SettingsContext,
    onOpenSection: (String) -> Unit = {},
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var query by remember { mutableStateOf("") }
    val connectionStatusColor = connectionColor(ctx.wsStatus, p)

    // HA Token 状态摘要：进设置页时异步读取一次（与二级页详情同源）
    var keysValue by remember { mutableStateOf("检查中…") }
    LaunchedEffect(ctx.apiClient) {
        runCatching { PrefsApi(ctx.apiClient).all() }
            .onSuccess { prefs ->
                // 服务端以字符串 "true"/"false" 回传；用 content 比较避免对 booleanOrNull 实现细节的依赖
                val raw = (prefs["ha_token_configured"] as? JsonPrimitive)?.content
                keysValue = if (raw == "true") "HA Token 已配置" else "HA Token 未配置"
            }
            .onFailure { keysValue = "不可用" }
    }

    // 主页每行的状态摘要，与二级页详情同源。列表很小，重组时直接重算即可。
    val agentPref by AssistantPrefs.agent.collectAsState()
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
        themeStoreValue = ctx.theme.store.state.appliedId.ifBlank { "未应用主题包" },
        autoValue = "支付通知入账",
        notifyValue = if (NativePrefs.isImDnd(LocalContext.current)) "免打扰开" else "免打扰关",
        assistantValue = (agentPref.ifBlank { "自动智能体" }),
        showUsers = ctx.session.isAdmin,
    ).let { filterGroups(it, query) }

    Scaffold(containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            // 小米式大标题 + 搜索框（平面背景，跟随页面滚动）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(t.topBarBackground)
                    // 状态栏 inset 已由 Scaffold 计入内容 padding，这里不再叠加，避免重复留白
                    .padding(horizontal = PagePadding.horizontal),
            ) {
                Spacer(Modifier.height(t.space3))
                Text(
                    text = "设置",
                    style = t.fontXL.copy(fontWeight = FontWeight.Bold),
                    color = p.textHi,
                )
                Spacer(Modifier.height(t.space3))
                SettingsSearchBar(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索设置项",
                )
                Spacer(Modifier.height(t.space2))
            }

            if (groups.isEmpty()) {
                EmptyState(title = "没有匹配的设置项", hint = "试试其它关键词")
            } else {
                Column(
                    modifier = Modifier.padding(horizontal = PagePadding.horizontal),
                    verticalArrangement = Arrangement.spacedBy(t.space3),
                ) {
                    groups.forEach { group ->
                        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                            group.entries.forEachIndexed { i, entry ->
                                SettingEntryRow(
                                    title = entry.title,
                                    sub = entry.sub,
                                    value = entry.value,
                                    valueColor = if (entry.id == SettingIds.CONNECTION) connectionStatusColor else null,
                                    glyphColor = if (entry.id == SettingIds.CONNECTION) connectionStatusColor else entry.glyph.color,
                                    glyph = entry.glyph.icon,
                                    drawDivider = i < group.entries.lastIndex,
                                    onClick = { onOpenSection(entry.id) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(t.space1))
                }
            }
        }
    }
}

/** 小米式搜索条：浅灰圆角底 + 放大镜 + 输入区（复用主题色与连续圆角） */
@Composable
private fun SettingsSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(DesignTokens.radiusChip)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(t.minTouch)
            .background(p.segmentTrack, shape)
            .padding(horizontal = t.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = "搜索",
            tint = p.textLow,
            modifier = Modifier.size(t.iconSizeSm),
        )
        Spacer(Modifier.size(t.space2))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(text = placeholder, style = t.fontMD.copy(color = p.textLow))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = t.fontMD.copy(color = p.textHi),
                cursorBrush = SolidColor(p.accentInk),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun syncStatusText(status: String): String = when (status) {
    "running" -> "同步中"
    "ok" -> "完成"
    "error" -> "异常"
    "skip" -> "跳过"
    else -> "空闲"
}
