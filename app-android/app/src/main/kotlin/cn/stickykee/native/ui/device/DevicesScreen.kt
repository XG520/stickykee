package cn.stickykee.native.ui.device

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.stickykee.native.common.api.ApiException
import cn.stickykee.native.common.api.EntityApi
import cn.stickykee.native.common.model.DisplayEntity
import cn.stickykee.native.common.realtime.EntityStateStore

/**
 * 设备列表最小页（S1 验收页）：
 *  - LaunchedEffect 拉一次 REST 全量实体
 *  - 观察 EntityStateStore.states，WS 推送到来时自动刷新
 *  - 每行显示 friendly_name + state
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    entityApi: EntityApi,
    store: EntityStateStore,
) {
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val states by store.states.collectAsState()

    LaunchedEffect(Unit) {
        try {
            val list = entityApi.listEntities()
            store.applyReplace(list)
            error = null
        } catch (e: ApiException) {
            error = e.message ?: "加载失败"
        } catch (e: Exception) {
            error = "网络错误: ${e.message}"
        } finally {
            loading = false
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("设备") }) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                loading -> CircularProgressIndicator()
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                states.isEmpty() -> Text("暂无设备", style = MaterialTheme.typography.bodyMedium)
                else -> EntityList(states.values.toList())
            }
        }
    }
}

@Composable
private fun EntityList(entities: List<DisplayEntity>) {
    LazyColumn(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        items(entities, key = { it.entityId }) { e ->
            Card(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = e.friendlyName.ifBlank { e.entityId },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = e.state,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
