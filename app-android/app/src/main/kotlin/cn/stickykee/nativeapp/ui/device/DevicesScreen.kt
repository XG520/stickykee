package cn.stickykee.nativeapp.ui.device

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Scaffold
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.SegmentedControl
import cn.stickykee.nativeapp.ui.scene.ScenesPane
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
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
@Composable
fun DevicesScreen(
    entityApi: EntityApi,
    sceneApi: SceneApi,
    store: EntityStateStore,
    onBack: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val t = DesignTokens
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

    // 根层 Box：提示为状态栏下方悬浮抽屉（纯浮层），与页面内容互不挤压
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "设备·场景",
                navigationContent = {
                    onBack?.let {
                        IconButtonSlot(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回桌面",
                            onClick = it,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            SegmentedControl(
                options = listOf("设备", "场景"),
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3),
            )

            if (tab == 1) {
                ScenesPane(api = sceneApi, snackbar = snackbar)
            } else {
                when {
                    loading && states.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "加载中…",
                            style = t.fontMD.copy(color = p.textMid),
                        )
                    }

                    error != null && states.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        // 状态必须有两个线索：图标 + 文字（EmptyState 已提供图标槽）
                        EmptyState(
                            title = error!!,
                            hint = "下拉重进本页重试",
                            actionLabel = "重试",
                            onAction = { scope.launch { reload() } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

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
        // 状态栏下方抽屉：滑出后自动收回，纯浮层不挤压页面内容
        AppSnackbarHost(snackbar)
    }
}

@Composable
private fun DevicePane(
    entities: List<DisplayEntity>,
    onToggle: (DisplayEntity) -> Unit,
) {
    val t = DesignTokens

    var query by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }

    val filtered = entities.filter { e ->
        (domain.isBlank() || e.domain == domain) &&
            (query.isBlank() || e.friendlyName.contains(query, ignoreCase = true) ||
                e.entityId.contains(query, ignoreCase = true))
    }.sortedWith(compareBy({ it.area.orEmpty() }, { it.friendlyName }))

    Column(modifier = Modifier.fillMaxSize()) {
        SearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = "搜索设备",
            modifier = Modifier.fillMaxWidth().padding(horizontal = t.space3, vertical = t.space2),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = t.space3),
            horizontalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            DOMAIN_LABELS.forEach { (key, label) ->
                Chip(
                    text = label,
                    selected = domain == key,
                    onClick = { domain = key },
                    tone = if (domain == key) ChipTone.Accent else ChipTone.Neutral,
                )
            }
        }

        if (filtered.isEmpty()) {
            EmptyState(
                title = "暂无设备",
                hint = "调整筛选条件或检查连接",
                modifier = Modifier.fillMaxSize(),
            )
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(t.space3, top = t.space2),
            verticalArrangement = Arrangement.spacedBy(t.space1),
        ) {
            val grouped = filtered.groupBy { it.area?.takeIf { a -> a.isNotBlank() } ?: "未分配区域" }
            grouped.forEach { (area, list) ->
                item(key = "header-$area") {
                    SectionHeader(
                        title = area,
                        modifier = Modifier.padding(top = t.space2, bottom = t.space0),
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
    val p = LocalPalette.current
    val t = DesignTokens

    val switchable = entity.domain in SWITCHABLE_DOMAINS
    val isOn = entity.state in setOf("on", "open", "playing")

    ListItemRow(
        title = entity.friendlyName.ifBlank { entity.entityId },
        sub = if (entity.state.isBlank()) "未知" else entity.state,
        modifier = Modifier.fillMaxWidth(),
        leadingContent = {
            // 状态非颜色线索：文字状态已在 sub，槽内用状态点（实心/空心）表达
            Box(
                modifier = Modifier
                    .size(t.leadingSlotSize)
                    .background(
                        color = if (switchable && isOn) p.ok else p.bgGlass2,
                        shape = RoundedCornerShape(t.radiusPill),
                    )
                    .border(
                        BorderStroke(t.strokeWidth, if (switchable && isOn) p.ok else p.hairline),
                        shape = RoundedCornerShape(t.radiusPill),
                    ),
            )
        },
        trailingContent = {
            if (switchable) {
                GlassToggle(checked = isOn, onCheckedChange = { onToggle(entity) })
            }
        },
    )
}
