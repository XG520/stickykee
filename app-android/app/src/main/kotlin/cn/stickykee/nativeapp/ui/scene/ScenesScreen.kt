package cn.stickykee.nativeapp.ui.scene

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 场景 / 自动化面板（设计文档 S4）。
 * 场景 = 一键触发；自动化 = 带开关的规则。数据全部来自实例级接口。
 */
@Composable
fun ScenesPane(
    api: SceneApi,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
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
            CircularProgressIndicator()
        }

        error != null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }

        else -> LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text("场景", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(4.dp))
            }
            if (scenes.isEmpty()) {
                item { Text("暂无场景", style = MaterialTheme.typography.bodySmall) }
            }
            items(scenes, key = { "scene-${it.entityId}" }) { scene ->
                Card(
                    onClick = {
                        scope.launch {
                            runCatching { api.triggerScene(scene.entityId) }
                                .onSuccess { snackbar.showSnackbar("已触发 ${scene.friendlyName}") }
                                .onFailure { snackbar.showSnackbar("触发失败：${it.message}") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(scene.friendlyName.ifBlank { scene.entityId }, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.PlayArrow, contentDescription = "触发场景")
                    }
                }
            }

            item {
                Text(
                    "自动化",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
                )
            }
            if (automations.isEmpty()) {
                item { Text("暂无自动化", style = MaterialTheme.typography.bodySmall) }
            }
            items(automations, key = { "auto-${it.entityId}" }) { auto ->
                val on = auto.state == "on"
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(auto.friendlyName.ifBlank { auto.entityId })
                            Text(
                                if (on) "已启用" else "已停用",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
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
                    }
                }
            }
        }
    }
}
