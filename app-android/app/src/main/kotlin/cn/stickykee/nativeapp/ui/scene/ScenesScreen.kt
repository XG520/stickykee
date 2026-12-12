package cn.stickykee.nativeapp.ui.scene

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkCountBadge
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIcons
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 场景 / 自动化面板（v2）：场景是「按一下」的动作，做成两列场景键；
 * 自动化是「开着还是关着」的规则，做成卡片行 + 开关。
 * 数据全部来自实例级接口，触发/开关失败只提示不伪造状态。
 */
@Composable
fun ScenesPane(
    api: SceneApi,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var scenes by remember { mutableStateOf<List<DisplayEntity>>(emptyList()) }
    var automations by remember { mutableStateOf<List<DisplayEntity>>(emptyList()) }
    var firing by remember { mutableStateOf("") }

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
            Text(text = "正在同步场景…", style = SkType.sub, color = p.textMid)
        }

        error != null -> SkEmpty(
            title = error!!,
            hint = "请检查网络或实例连接后重试",
            icon = SkIcons.domain("scene"),
            actionLabel = "重试",
            onAction = { scope.launch { reload() } },
            modifier = modifier.fillMaxSize(),
        )

        else -> LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Sk.pageH, end = Sk.pageH, top = 2.dp, bottom = Sk.listBottom),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SkSectionLabel(text = "一键场景", count = "${scenes.size} 个")
            }
            if (scenes.isEmpty()) {
                item {
                    SkSurface {
                        Text("暂无场景", style = SkType.rowTitle, color = p.textHi)
                        Spacer(Modifier.height(4.dp))
                        Text("在 Home Assistant 中创建场景后显示在这里", style = SkType.sub, color = p.textMid)
                    }
                }
            } else {
                val sceneRows = scenes.chunked(2)
                items(sceneRows.size) { rowIndex ->
                    val pair = sceneRows[rowIndex]
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { scene ->
                            SceneKey(
                                scene = scene,
                                busy = firing == scene.entityId,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (firing.isBlank()) {
                                        firing = scene.entityId
                                        scope.launch {
                                            runCatching { api.triggerScene(scene.entityId) }
                                                .onSuccess { snackbar.showSnackbar("已触发 ${scene.friendlyName}") }
                                                .onFailure { snackbar.showSnackbar("触发失败：${it.message}") }
                                            delay(240)
                                            firing = ""
                                        }
                                    }
                                },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkSectionLabel(
                        text = "自动化",
                        count = "${automations.size} 条",
                        modifier = Modifier.weight(1f),
                    )
                    val on = automations.count { it.state == "on" }
                    if (on > 0) SkCountBadge("$on 运行中", p.ok)
                }
            }
            if (automations.isEmpty()) {
                item {
                    SkSurface {
                        Text("暂无自动化", style = SkType.rowTitle, color = p.textHi)
                        Spacer(Modifier.height(4.dp))
                        Text("在 Home Assistant 中创建自动化后显示在这里", style = SkType.sub, color = p.textMid)
                    }
                }
            } else {
                item {
                    SkSurface(contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                        automations.forEach { auto ->
                            val on = auto.state == "on"
                            SkRow(
                                title = auto.friendlyName.ifBlank { auto.entityId },
                                sub = if (on) "运行中 · 满足条件即执行" else "已停用",
                                icon = SkIcons.domain("automation"),
                                tone = SkIcons.domainTone("automation"),
                                solidBadge = on,
                                trailing = {
                                    SkSwitch(
                                        checked = on,
                                        onCheckedChange = { next ->
                                            scope.launch {
                                                runCatching { api.toggleAutomation(auto.entityId, next) }
                                                    .onFailure { snackbar.showSnackbar("操作失败：${it.message}") }
                                                delay(300)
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
        }
    }
}

/** 场景键：徽章 + 名称 + 「执行」，整块可点，触发中显示状态而不是弹窗 */
@Composable
private fun SceneKey(
    scene: DisplayEntity,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val tone = SkIcons.domainTone("scene")
    SkSurface(modifier = modifier, tint = tone, tintAlpha = if (busy) 0.16f else 0.07f, onClick = onClick) {
        SkIconBadge(icon = SkIcons.domain("scene"), tone = tone, solid = busy)
        Spacer(Modifier.height(14.dp))
        Text(
            text = scene.friendlyName.ifBlank { scene.entityId },
            style = SkType.rowTitle,
            color = p.textHi,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (busy) "正在执行…" else "点击执行",
            style = SkType.sub,
            color = if (busy) p.accentInk else p.textMid,
            maxLines = 1,
        )
    }
}
