package cn.stickykee.nativeapp.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SearchOff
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
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.EntityApi
import cn.stickykee.nativeapp.common.api.SceneApi
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.ui.components.AppSnackbarHost
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkChip
import cn.stickykee.nativeapp.ui.design.SkCountBadge
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkHero
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkIcons
import cn.stickykee.nativeapp.ui.design.SkPage
import cn.stickykee.nativeapp.ui.design.SkRow
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.scene.ScenesPane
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

private val ON_STATES = setOf("on", "open", "playing", "heat", "cool", "auto", "dry")

/**
 * 设备·场景页（v2「柔光层」）：大页头 → 运行摘要 → 分段控件 → 搜索/域筛选 → 区域卡片列表。
 *
 * 与旧实现相比只换视觉与信息分层：数据源、REST 全量加载、WS 实时覆盖、乐观开关与失败回滚
 * 全部保持原逻辑；所有交互仍走「点击 → 请求 → store 乐观更新」这条唯一路径。
 */
@Composable
fun DevicesScreen(
    entityApi: EntityApi,
    sceneApi: SceneApi,
    store: EntityStateStore,
    onOpenNotifications: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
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

    LaunchedEffect(entityApi) { reload() }

    val all = states.values.toList()
    // persistent_notification 是服务端合成的通知实体，单独进通知页，不混进设备列表
    val devices = all.filter { it.domain != "persistent_notification" }
    val notifCount = all.size - devices.size
    val onCount = devices.count { it.state in ON_STATES }
    val subtitle = when {
        loading && all.isEmpty() -> "正在同步家庭状态…"
        devices.isEmpty() -> "还没有可用设备"
        else -> "${devices.size} 台设备 · $onCount 台运行中"
    }

    Box(Modifier.fillMaxSize()) {
        SkPage {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                SkHero(
                    title = "设备·场景",
                    subtitle = subtitle,
                    onBack = onBack,
                    actions = {
                        // 通知收进页头动作位（带角标），把首屏整行高度还给设备列表
                        SkIconButton(
                            icon = Icons.Outlined.Notifications,
                            contentDescription = if (notifCount > 0) "通知，$notifCount 条提醒" else "通知",
                            onClick = onOpenNotifications,
                            badge = if (notifCount > 0) "$notifCount" else null,
                        )
                        SkIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "重新同步",
                            onClick = { scope.launch { reload() } },
                        )
                    },
                )

                SkSegmented(
                    options = listOf("设备", "场景"),
                    selectedIndex = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.padding(horizontal = Sk.pageH, vertical = 12.dp),
                )

                if (tab == 1) {
                    ScenesPane(api = sceneApi, snackbar = snackbar)
                } else {
                    when {
                        loading && devices.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("正在同步家庭状态…", style = SkType.sub, color = p.textMid)
                        }

                        error != null && devices.isEmpty() -> SkEmpty(
                            title = error!!,
                            hint = "检查网络或实例连接后重试",
                            icon = Icons.Rounded.SearchOff,
                            actionLabel = "重试",
                            onAction = { scope.launch { reload() } },
                            modifier = Modifier.fillMaxSize(),
                        )

                        else -> DevicePane(
                            entities = devices,
                            onToggle = { e ->
                                val turningOn = e.state !in ON_STATES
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
            AppSnackbarHost(snackbar)
        }
    }
}

@Composable
private fun DevicePane(
    entities: List<DisplayEntity>,
    onToggle: (DisplayEntity) -> Unit,
) {
    val p = LocalPalette.current
    var query by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }

    val filtered = entities.filter { e ->
        (domain.isBlank() || e.domain == domain) &&
            (query.isBlank() || e.friendlyName.contains(query, ignoreCase = true) ||
                e.entityId.contains(query, ignoreCase = true))
    }.sortedWith(compareBy({ it.area.orEmpty() }, { it.friendlyName }))

    // 各域台数：筛选标签直接给出"有多少"，不点进去也知道分布
    val domainCounts = remember(entities) { entities.groupingBy { it.domain }.eachCount() }

    Column(Modifier.fillMaxSize()) {
        SkSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = "搜索设备名称或实体 ID",
            modifier = Modifier.padding(horizontal = Sk.pageH),
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = Sk.pageH, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(DOMAIN_LABELS.entries.toList(), key = { it.key }) { (key, label) ->
                val count = if (key.isEmpty()) entities.size else domainCounts[key] ?: 0
                if (key.isEmpty() || count > 0) {
                    SkChip(
                        text = "$label $count",
                        selected = domain == key,
                        onClick = { domain = key },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            SkEmpty(
                title = if (query.isBlank()) "暂无设备" else "没有匹配的设备",
                hint = if (query.isBlank()) "在 Home Assistant 中添加设备后会出现在这里" else "换个关键词或切换筛选条件",
                icon = Icons.Rounded.SearchOff,
                modifier = Modifier.fillMaxSize(),
            )
            return@Column
        }

        val grouped = filtered.groupBy { it.area?.takeIf { a -> a.isNotBlank() } ?: "未分配区域" }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Sk.pageH, end = Sk.pageH, top = 2.dp, bottom = Sk.listBottom),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            grouped.forEach { (area, list) ->
                val onInArea = list.count { it.state in ON_STATES }
                item(key = "head-$area") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SkSectionLabel(
                            text = area,
                            count = "${list.size} 台",
                            modifier = Modifier.weight(1f),
                        )
                        if (onInArea > 0) SkCountBadge("$onInArea 开", p.ok)
                    }
                }
                item(key = "card-$area") {
                    SkSurface(contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                        list.forEach { e ->
                            EntityRow(e, onToggle = onToggle)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntityRow(entity: DisplayEntity, onToggle: (DisplayEntity) -> Unit) {
    val switchable = entity.domain in SWITCHABLE_DOMAINS
    val isOn = entity.state in ON_STATES
    val tone = SkIcons.domainTone(entity.domain)

    SkRow(
        title = entity.friendlyName.ifBlank { entity.entityId },
        // 可开关设备：右侧开关本身就是状态，不再重复一行「已关闭」；
        // 不可开关的设备：读数带单位，枚举状态译成中文，避免生造英文/裸数字。
        sub = if (switchable) null else entitySubText(entity),
        icon = SkIcons.domain(entity.domain),
        tone = tone,
        solidBadge = switchable && isOn,
        trailing = if (switchable) {
            { SkSwitch(checked = isOn, onCheckedChange = { onToggle(entity) }) }
        } else {
            null
        },
    )
}

/** 设备行副标题：数值读数补单位，常见枚举状态译成中文；未知状态原样返回。 */
private fun entitySubText(entity: DisplayEntity): String? {
    val raw = entity.state.trim()
    if (raw.isEmpty()) return "未知"
    val unit = entity.unit?.trim().orEmpty()
    if (raw.toDoubleOrNull() != null) return if (unit.isNotEmpty()) "$raw $unit" else raw
    if (entity.domain == "binary_sensor") {
        return when (raw) {
            "on" -> "已触发"
            "off" -> "未触发"
            "unavailable" -> "不可用"
            else -> raw
        }
    }
    return when (raw) {
        "on" -> "已开启"
        "off" -> "已关闭"
        "open" -> "已打开"
        "closed" -> "已关闭"
        "opening" -> "正在打开"
        "closing" -> "正在关闭"
        "playing" -> "播放中"
        "paused" -> "已暂停"
        "idle" -> "待机"
        "standby" -> "待机"
        "heat" -> "制热"
        "cool" -> "制冷"
        "auto" -> "自动"
        "dry" -> "除湿"
        "fan_only" -> "送风"
        "heating" -> "制热中"
        "cooling" -> "制冷中"
        "docked" -> "已回充"
        "cleaning" -> "清扫中"
        "returning" -> "回充中"
        "locked" -> "已上锁"
        "unlocked" -> "已解锁"
        "home" -> "在家"
        "not_home" -> "离家"
        "sunny" -> "晴"
        "partlycloudy" -> "多云"
        "cloudy" -> "阴"
        "rainy" -> "雨"
        "snowy" -> "雪"
        "fog" -> "雾"
        "windy" -> "大风"
        "lightning" -> "雷雨"
        "above_horizon" -> "白天"
        "below_horizon" -> "夜晚"
        "unavailable" -> "不可用"
        "unknown" -> "未知"
        else -> raw
    }
}
