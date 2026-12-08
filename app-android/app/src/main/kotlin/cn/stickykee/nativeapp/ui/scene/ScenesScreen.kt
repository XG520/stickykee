package cn.stickykee.nativeapp.ui.scene

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 场景 / 自动化面板（设计文档 S4）。
 * 场景 = 一键触发；自动化 = 带开关的规则。数据全部来自实例级接口。
 * 作为「设备·场景」页 SegmentedControl 之后的嵌套内容面板，不自带顶栏。
 */
@Composable
fun ScenesPane(
    api: SceneApi,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var scenes by remember { mutableStateOf<List<DisplayEntity>>(emptyList()) }
    var automations by remember { mutableStateOf<List<DisplayEntity>>(emptyList()) }

    suspend fun reload() {
        loading = true
        runCatching {
            scenes = api.listScenes()
            automations = api.listAutomations()
            error = null
        }.onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    when {
        loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = "加载中…", style = t.fontMD.copy(color = p.textMid))
        }

        error != null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                title = error!!,
                hint = "请检查网络后重试",
                actionLabel = "重试",
                onAction = { scope.launch { reload() } },
            )
        }

        else -> LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(t.space2),
            verticalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            item {
                SectionHeader(title = "场景")
            }
            if (scenes.isEmpty()) {
                item {
                    EmptyState(title = "暂无场景", hint = "在 Home Assistant 中创建场景后显示在这里")
                }
            }
            items(scenes, key = { "scene-${it.entityId}" }) { scene ->
                ListItemRow(
                    title = scene.friendlyName.ifBlank { scene.entityId },
                    sub = "点击触发该场景",
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = "触发场景",
                            tint = p.accentInk,
                            modifier = Modifier.size(t.iconSize),
                        )
                    },
                    onClick = {
                        scope.launch {
                            runCatching { api.triggerScene(scene.entityId) }
                                .onSuccess { snackbar.showSnackbar("已触发 ${scene.friendlyName}") }
                                .onFailure { snackbar.showSnackbar("触发失败：${it.message}") }
                        }
                    },
                )
            }

            item {
                SectionHeader(title = "自动化")
            }
            if (automations.isEmpty()) {
                item {
                    EmptyState(title = "暂无自动化", hint = "在 Home Assistant 中创建自动化后显示在这里")
                }
            }
            items(automations, key = { "auto-${it.entityId}" }) { auto ->
                val on = auto.state == "on"
                ListItemRow(
                    title = auto.friendlyName.ifBlank { auto.entityId },
                    sub = if (on) "已启用" else "已停用",
                    trailingContent = {
                        GlassToggle(
                            checked = on,
                            onCheckedChange = { next ->
                                scope.launch {
                                    runCatching { api.toggleAutomation(auto.entityId, next) }
                                        .onFailure { snackbar.showSnackbar("操作失败：${it.message}") }
                                    delay(300) // 等 HA 状态回推
                                    reload()
                                }
                            },
                        )
                    },
                )
            }
        }
    }
}
