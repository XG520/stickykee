package cn.stickykee.native.ui.scene

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.stickykee.native.common.api.SceneApi
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScenesScreen(
    api: SceneApi,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope() // 点击事件使用协程作用域
    val snackbarHostState = remember { SnackbarHostState() } // Snackbar 状态
    val scenes = remember { mutableStateOf<List<JsonObject>>(emptyList()) } // 场景列表状态

    LaunchedEffect(Unit) {
        scenes.value = api.listScenes().orEmpty() // 进入页面拉取场景列表
    }

    fun triggerScene(scene: JsonObject) {
        val entityId = scene.entityIdOrNull() ?: return // 缺少 entity_id 不触发
        val sceneName = scene.aliasOrNull() ?: "未命名场景" // 场景显示名
        scope.launch {
            api.triggerScene(entityId) // 调用触发接口
            snackbarHostState.showSnackbar("已触发场景 $sceneName") // 成功提示
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("场景") }, // 页面标题
                navigationIcon = {
                    IconButton(onClick = onBack) { // 返回按钮
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) } // Snackbar 宿主
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding), // 应用 Scaffold 内边距
            contentPadding = PaddingValues(12.dp) // 列表内容内边距
        ) {
            items(scenes.value, key = { it["entity_id"]?.jsonPrimitive?.contentOrNull ?: it.hashCode() }) { scene -> // 渲染单个场景
                val sceneName = scene.aliasOrNull() ?: "未命名场景" // 场景显示名

                Card(
                    onClick = { triggerScene(scene) }, // 点击卡片触发场景
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp), // 卡片间距
                    contentPadding = PaddingValues(12.dp) // 卡片内容内边距
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = sceneName,
                            modifier = Modifier.weight(1f) // 名称占满剩余宽度
                        )
                        IconButton(onClick = { triggerScene(scene) }) { // 右侧播放按钮触发场景
                            Icon(Icons.Filled.PlayArrow, contentDescription = "触发场景")
                        }
                    }
                }
            }
        }
    }
}

private fun JsonObject.aliasOrNull(): String? {
    return this["alias"]?.jsonPrimitive?.contentOrNull // 优先取 alias
        ?: this["name"]?.jsonPrimitive?.contentOrNull // 回退取 name
}

private fun JsonObject.entityIdOrNull(): String? {
    return this["entity_id"]?.jsonPrimitive?.contentOrNull // 取 entity_id
}