package cn.stickykee.nativeapp.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import cn.stickykee.nativeapp.ui.card.remoteServiceForDomain
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 单个遥控器按键的绑定配置：长按卡内某一键弹出，为该键选择目标实体。
 * 服务与命令沿用出厂默认（toggle / send_command + 命令码），选实体即完成绑定。
 */
@Composable
fun RemoteKeyBindSheet(
    key: RemoteKey,
    entities: Map<String, DisplayEntity>,
    onSave: (RemoteKey) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var local by remember { mutableStateOf(key) }
    var q by remember { mutableStateOf("") }
    val query = q.trim().lowercase()

    val candidates = entities.values
        .filter { it.entityId.isNotBlank() }
        .filter { it.domain in REMOTE_BIND_DOMAINS || it.entityId == local.entity }
        .filter {
            query.isBlank() ||
                displayName(it).lowercase().contains(query) ||
                it.entityId.lowercase().contains(query)
        }
        .sortedBy { displayName(it) }

    val boundEntity = entities[local.entity]
    val boundLabel = boundEntity?.let(::displayName) ?: local.entity

    GlassSheet(title = "配置「${remoteKeyDef(key.key).label}」按键", onDismissRequest = onDismiss, scrollableContent = true) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.accentPale)
                .padding(horizontal = t.space2, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(remoteKeyDef(key.key).icon, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(16.dp))
            Text(
                if (boundLabel.isBlank()) "选择下方实体后，按键将直接调用该实体"
                else "调用「$boundLabel」执行「${local.command.ifBlank { local.service }}」",
                style = t.fontSM.copy(color = p.accentInk),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        AddSearch(value = q, onValueChange = { q = it }, modifier = Modifier.padding(top = t.space2))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space2)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            BindRow(
                title = "解绑此按键", subtitle = "发送命令时不再带实体", state = "",
                onClick = {
                    val def = remoteKeyDef(key.key)
                    local = local.copy(entity = "", service = def.defaultService, command = def.defaultCommand)
                },
            )
            if (candidates.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = t.space4), contentAlignment = Alignment.Center) {
                    Text("没有可绑定的可控设备", style = t.fontSM.copy(color = p.textLow), maxLines = 1)
                }
            } else {
                candidates.forEach { e ->
                    BindRow(
                        title = displayName(e), subtitle = e.entityId,
                        state = if (local.entity.isNotBlank() && local.entity == e.entityId) "已绑定" else stateText(e),
                        onClick = {
                            local = local.copy(
                                entity = e.entityId,
                                service = remoteServiceForDomain(e.domain, local.service),
                            )
                        },
                    )
                }
            }
        }

        // 可保存：已选实体；或原本绑定了实体、本次执行解绑（允许保存为空）。
        val bound = local.entity.isNotBlank()
        val canSave = bound || key.entity.isNotBlank()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space3)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(if (canSave) p.accent else p.bgGlass2)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = canSave,
                ) { onSave(local) }
                .padding(vertical = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (bound) "保存" else "解绑此按键",
                style = t.fontMD.copy(
                    color = if (canSave) p.accentInk else p.textLow,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }
        Spacer(Modifier.height(t.space4))
    }
}

/**
 * 遥控器按键列表（卡片级配置入口）：列出全部 17 键，显示各自绑定的实体；
 * 点某一行再进入该键的单键绑定面板。
 */
@Composable
fun RemoteKeysSheet(
    keys: List<RemoteKey>,
    entities: Map<String, DisplayEntity>,
    onlineSensor: String = "",
    onlineInfo: RemoteOnlineInfo = RemoteOnlineInfo(),
    onPickOnlineSensor: (() -> Unit)? = null,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    GlassSheet(title = "配置遥控器按键", onDismissRequest = onDismiss, scrollableContent = true) {
        if (onPickOnlineSensor != null) {
            val sensorSub = when {
                onlineSensor.isNotBlank() -> "手动指定 · $onlineSensor"
                onlineInfo.sensorId.isNotBlank() -> "自动识别 · ${onlineInfo.sensorId}"
                else -> "未找到状态传感器，点此选择"
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.bgGlass1)
                    .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
            ) {
                BindRow(
                    title = "在线传感器",
                    subtitle = sensorSub,
                    state = when (onlineInfo.online) {
                        true -> "在线"
                        false -> "离线"
                        null -> ""
                    },
                    stateColor = when (onlineInfo.online) {
                        true -> p.ok
                        false -> p.err
                        null -> null
                    },
                    onClick = onPickOnlineSensor,
                )
            }
            Spacer(Modifier.height(t.space2))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            keys.forEach { key ->
                val def = remoteKeyDef(key.key)
                val bound = key.entity
                val boundName = if (bound.isNotBlank()) entities[bound]?.let(::displayName) ?: bound else ""
                KeyRow(
                    def = def,
                    subtitle = boundName.ifBlank { "未绑定实体" },
                    bound = bound.isNotBlank(),
                    onClick = { onPick(key.key) },
                )
            }
        }
        Spacer(Modifier.height(t.space4))
    }
}

/**
 * 遥控器「在线传感器」选择页：决定卡片右上角提示灯的红/绿状态；
 * 传感器离线（unavailable / unknown / 离线）时整张遥控器按键置灰且不执行。
 */
@Composable
fun RemoteOnlineSensorSheet(
    currentSensor: String,
    autoResolved: String,
    entities: Map<String, DisplayEntity>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var q by remember { mutableStateOf("") }
    val query = q.trim().lowercase()
    val domains = setOf("sensor", "binary_sensor", "media_player", "remote", "device_tracker")
    val relevantWords = listOf("电视", "tv", "在线", "离线", "online", "状态", "status", "ping", "connect", "连接")
    fun relevant(e: DisplayEntity): Boolean {
        if (e.entityId == autoResolved && autoResolved.isNotBlank()) return true
        val text = (e.entityId + " " + e.friendlyName).lowercase()
        return relevantWords.any { text.contains(it) }
    }
    val all = entities.values
        .filter { it.entityId.isNotBlank() && it.domain in domains }
        .filter { e ->
            query.isNotBlank() || relevant(e)
        }
        .filter { e ->
            query.isBlank() ||
                displayName(e).lowercase().contains(query) ||
                e.entityId.lowercase().contains(query)
        }
        .sortedWith(compareBy<DisplayEntity>({ if (it.entityId == autoResolved) 0 else if (relevant(it)) 1 else 2 }, { displayName(it) }))

    GlassSheet(title = "选择在线传感器", onDismissRequest = onDismiss, scrollableContent = true) {
        Text(
            "传感器为关机/离线时遥控器按键将置灰且不执行，避免触发离线设备报错。留空则按已绑定按键自动识别。",
            style = t.fontSM.copy(color = p.textMid),
        )
        AddSearch(value = q, onValueChange = { q = it }, modifier = Modifier.padding(top = t.space2))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = t.space2)
                .clip(RoundedCornerShape(t.radiusCard))
                .background(p.bgGlass1)
                .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
        ) {
            BindRow(
                title = "自动识别",
                subtitle = autoResolved.ifBlank { "按已绑定按键自动匹配状态传感器" }
                    .let { if (it.startsWith("sensor.") || it.startsWith("binary_sensor.") || it.startsWith("media_player.")) "当前匹配：$it" else it },
                state = if (currentSensor.isBlank()) "已选" else "",
                onClick = { onPick("") },
            )
            if (all.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = t.space4), contentAlignment = Alignment.Center) {
                    Text("没有匹配的传感器，换个关键词试试", style = t.fontSM.copy(color = p.textLow), maxLines = 1)
                }
            } else {
                all.forEach { e ->
                    BindRow(
                        title = displayName(e),
                        subtitle = e.entityId,
                        state = if (currentSensor == e.entityId) "已选" else e.state,
                        stateColor = when {
                            currentSensor == e.entityId -> p.accentInk
                            e.state.trim().lowercase() in setOf("unavailable", "unknown", "离线", "offline", "关机", "已关机", "off", "待机", "standby") -> p.err
                            else -> null
                        },
                        onClick = { onPick(e.entityId) },
                    )
                }
            }
        }
        Spacer(Modifier.height(t.space4))
    }
}

@Composable
private fun KeyRow(
    def: cn.stickykee.nativeapp.ui.card.RemoteKeyDef,
    subtitle: String,
    bound: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = t.space2, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (bound) p.accentPale else p.bgGlass2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(def.icon, contentDescription = def.label, tint = if (bound) p.accentInk else p.textHi, modifier = Modifier.size(17.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(def.label, style = t.fontMD.copy(color = p.textHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = t.fontXS.copy(color = if (bound) p.accentInk else p.textLow), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = p.textLow, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BindRow(
    title: String,
    subtitle: String,
    state: String,
    stateColor: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = t.space2, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space2),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = t.fontMD.copy(color = p.textHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = t.fontXS.copy(color = p.textLow), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (state.isNotBlank()) Text(state, style = t.fontXS.copy(color = stateColor ?: p.textMid, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}
