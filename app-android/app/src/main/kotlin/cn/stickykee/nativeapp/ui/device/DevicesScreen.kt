package cn.stickykee.nativeapp.ui.device

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.scene.ScenesPane
import kotlinx.coroutines.launch

/** 可控（支持 homeassistant.toggle）且适合开关控件的域。 */
private val SWITCHABLE_DOMAINS = setOf(
    "light", "switch", "fan", "input_boolean", "humidifier", "siren", "automation",
)

private val DOMAIN_LABELS = linkedMapOf(
    "" to "全部",
    "light" to "灯光",
    "switch" to "开关",
    "climate" to "空调",
    "cover" to "窗帘",
    "media_player" to "影音",
    "sensor" to "传感器",
    "binary_sensor" to "传感器",
    "fan" to "风扇",
    "lock" to "门锁",
    "camera" to "摄像头",
    "vacuum" to "扫地机",
)

/**
 * 设备·场景页（S4，对齐 APK 端「设备/自动化」合并结构）。
 *  - 设备段：按区域分组，状态来自 EntityStateStore（WS 实时），可开关实体乐观更新
 *  - 场景段：场景闪耀触发 + 自动化开关
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    entityApi: EntityApi,
    sceneApi: SceneApi,
    store: EntityStateStore,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val states by store.states.collectAsState()
    var tab by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        loading = true
        runCatching { entityApi.listEntities() }
            .onSuccess {
                store.applyReplace(it)
                error = null
            }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    // 进页面拉一次 REST 全量；WS 首帧到达后 store 会自动覆盖
    LaunchedEffect(entityApi) { reload() }

    Scaffold(
        topBar = { TopAppBar(title = { Text("设备·场景") }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("设备") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("场景") })
            }

            if (tab == 1) {
                ScenesPane(api = sceneApi, snackbar = snackbar)
            } else {
                when {
                    loading && states.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }

                    error != null && states.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { Text(error!!, color = MaterialTheme.colorScheme.error) }

                    else -> DevicePane(
                        entities = states.values.toList(),
                        onToggle = { e ->
                            val turningOn = e.state !in setOf("on", "open", "playing")
                            scope.launch {
                                runCatching { entityApi.toggle(e.entityId) }
                                    .onSuccess {
                                        store.applyIncrement(
                                            listOf(e.copy(state = if (turningOn) "on" else "off")),
                                        )
                                    }
                                    .onFailure {
                                        snackbar.showSnackbar("操作失败：${it.message}")
                                        reload()
                                    }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DevicePane(
    entities: List<DisplayEntity>,
    onToggle: (DisplayEntity) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }

    val filtered = entities.filter { e ->
        (domain.isBlank() || e.domain == domain) &&
            (query.isBlank() || e.friendlyName.contains(query, ignoreCase = true) ||
                e.entityId.contains(query, ignoreCase = true))
    }.sortedWith(compareBy({ it.area.orEmpty() }, { it.friendlyName }))

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("搜索设备") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DOMAIN_LABELS.forEach { (key, label) ->
                FilterChip(
                    selected = domain == key,
                    onClick = { domain = key },
                    label = { Text(label) },
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无设备", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val grouped = filtered.groupBy { it.area?.takeIf { a -> a.isNotBlank() } ?: "未分配区域" }
            grouped.forEach { (area, list) ->
                item(key = "header-$area") {
                    Text(
                        area,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                items(list, key = { it.entityId }) { e ->
                    EntityRow(e, onToggle = onToggle)
                }
            }
        }
    }
}

@Composable
private fun EntityRow(entity: DisplayEntity, onToggle: (DisplayEntity) -> Unit) {
    val switchable = entity.domain in SWITCHABLE_DOMAINS
    val isOn = entity.state in setOf("on", "open", "playing")

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(entity.friendlyName.ifBlank { entity.entityId })
                Text(
                    if (entity.state.isBlank()) "未知" else entity.state,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (switchable) {
                Switch(checked = isOn, onCheckedChange = { onToggle(entity) })
            }
        }
    }
}
