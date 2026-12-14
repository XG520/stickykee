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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.RemoteKey
import cn.stickykee.nativeapp.ui.card.remoteKeyDef
import cn.stickykee.nativeapp.ui.components.GlassSheet
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 遥控器预设卡面板：桌面卡片只画迷你预览，点卡片在本面板内完成全部按键操作。
 * 17 键按 顶行（电源/控制中心/语音助手/静音）+ 中部方向键与音量亮度 + 底行（菜单/多任务/返回/主页）排布。
 */
@Composable
fun RemotePanelSheet(
    keys: List<RemoteKey>,
    entities: Map<String, DisplayEntity>,
    onKey: (RemoteKey) -> Unit,
    onConfig: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val bound = keys.count { it.entity.isNotBlank() }

    GlassSheet(title = "电视遥控器", onDismissRequest = onDismiss, scrollableContent = true) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = t.space2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (bound == 0) "尚未绑定设备，可在配置里逐键绑定" else "已绑定 $bound/${keys.size} 键",
                style = t.fontXS.copy(color = p.textMid),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(p.bgGlass2)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = onConfig,
                    )
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Tune, contentDescription = "配置按键", tint = p.accentInk, modifier = Modifier.size(18.dp))
            }
        }

        fun find(key: String) = keys.firstOrNull { it.key == key } ?: RemoteKey(key = key, label = remoteKeyDef(key).label)

        // 顶行：电源 / 控制中心 / 语音助手 / 静音
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = t.space2),
            horizontalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            listOf("power", "center", "focus", "mute").forEach { k ->
                RemotePadButton(
                    def = remoteKeyDef(k),
                    bound = find(k).entity.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = { onKey(find(k)) },
                )
            }
        }

        // 中部：亮度竖列 / 方向键 / 音量竖列
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = t.space3),
            horizontalArrangement = Arrangement.spacedBy(t.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(t.space2),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                listOf("brightness_up", "brightness_down").forEach { k ->
                    RemotePadButton(
                        def = remoteKeyDef(k), bound = find(k).entity.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(), onClick = { onKey(find(k)) },
                    )
                }
            }
            RemoteDpad(
                find("up"), find("left"), find("ok"), find("right"), find("down"),
                onKey = onKey, modifier = Modifier.weight(1.4f),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(t.space2),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                listOf("volume_up", "volume_down").forEach { k ->
                    RemotePadButton(
                        def = remoteKeyDef(k), bound = find(k).entity.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(), onClick = { onKey(find(k)) },
                    )
                }
            }
        }

        // 底行：菜单 / 多任务 / 返回 / 主页
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = t.space3),
            horizontalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            listOf("menu", "tasks", "back", "home").forEach { k ->
                RemotePadButton(
                    def = remoteKeyDef(k),
                    bound = find(k).entity.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = { onKey(find(k)) },
                )
            }
        }
        Spacer(Modifier.height(t.space4))
    }
}

@Composable
private fun RemotePadButton(
    def: cn.stickykee.nativeapp.ui.card.RemoteKeyDef,
    bound: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val bg = if (def.accent) p.accent.copy(alpha = 0.18f) else p.bgGlass1
    val fg = if (def.accent) p.accentInk else p.textHi
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(t.radiusCard))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick,
            )
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(def.icon, contentDescription = def.label, tint = fg, modifier = Modifier.size(22.dp))
        Text(
            def.label + if (bound) " ·" else "",
            style = t.fontXS.copy(color = if (bound) p.accentInk else p.textMid, fontWeight = FontWeight.Medium),
            maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RemoteDpad(
    up: RemoteKey, left: RemoteKey, ok: RemoteKey, right: RemoteKey, down: RemoteKey,
    onKey: (RemoteKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(t.space2)) {
        DpadArrow(remoteKeyDef("up").icon, "上", okIcon = false, onClick = { onKey(up) })
        Row(horizontalArrangement = Arrangement.spacedBy(t.space2), verticalAlignment = Alignment.CenterVertically) {
            DpadArrow(remoteKeyDef("left").icon, "左", okIcon = false, onClick = { onKey(left) })
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(p.accent.copy(alpha = 0.18f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = { onKey(ok) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(remoteKeyDef("ok").icon, contentDescription = "确定", tint = p.accentInk, modifier = Modifier.size(24.dp))
            }
            DpadArrow(remoteKeyDef("right").icon, "右", okIcon = false, onClick = { onKey(right) })
        }
        DpadArrow(remoteKeyDef("down").icon, "下", okIcon = false, onClick = { onKey(down) })
    }
}

@Composable
private fun DpadArrow(icon: ImageVector, label: String, okIcon: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(p.bgGlass1)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = p.textHi, modifier = Modifier.size(22.dp))
    }
}

/**
 * 遥控器按键绑定配置：列出 17 个键，逐键选择目标实体；未绑定的键在面板里点按会提示。
 * 服务与命令沿用出厂默认（toggle / send_command + 命令码），选实体即完成绑定。
 */
@Composable
fun RemoteKeysSheet(
    keys: List<RemoteKey>,
    entities: Map<String, DisplayEntity>,
    onSave: (List<RemoteKey>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var local by remember { mutableStateOf(keys) }
    var picking by remember { mutableStateOf<String?>(null) }

    fun labelOf(entityId: String): String =
        entities[entityId]?.let(::displayName) ?: entityId.ifBlank { "未绑定" }

    GlassSheet(title = "配置遥控器按键", onDismissRequest = onDismiss, scrollableContent = true) {
        if (picking != null) {
            val pickKey = picking!!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.accentPale)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = { picking = null },
                    )
                    .padding(horizontal = t.space2, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Outlined.ChevronLeft, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(16.dp))
                Text(
                    "为「${remoteKeyDef(pickKey).label}」选择设备",
                    style = t.fontSM.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = t.space2)
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.bgGlass1)
                    .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
            ) {
                Column {
                    // 解绑当前键
                    RemoteEntityRow(
                        title = "解绑此按键", subtitle = "发送命令时不再带实体", state = "",
                        onClick = {
                            local = local.map { if (it.key == pickKey) it.copy(entity = "") else it }
                            picking = null
                        },
                    )
                    entities.values.sortedBy { displayName(it) }.forEach { e ->
                        RemoteEntityRow(
                            title = displayName(e), subtitle = e.entityId,
                            state = if (local.firstOrNull { it.key == pickKey }?.entity == e.entityId) "已绑定" else stateText(e),
                            onClick = {
                                local = local.map { if (it.key == pickKey) it.copy(entity = e.entityId) else it }
                                picking = null
                            },
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = t.space2)
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.bgGlass1)
                    .border(1.dp, p.hairline, RoundedCornerShape(t.radiusCard)),
            ) {
                local.forEachIndexed { i, key ->
                    if (i > 0) Box(
                        Modifier.fillMaxWidth().padding(start = 56.dp, end = t.space2)
                            .height(1.dp).background(p.divider),
                    )
                    RemoteEntityRow(
                        icon = remoteKeyDef(key.key).icon,
                        title = key.label,
                        subtitle = key.entity.ifBlank { "未绑定设备" },
                        state = labelOf(key.entity),
                        onClick = { picking = key.key },
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = t.space3)
                    .clip(RoundedCornerShape(t.radiusCard))
                    .background(p.accent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = { onSave(local) },
                    )
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("保存绑定", style = t.fontMD.copy(color = p.accentInk, fontWeight = FontWeight.SemiBold))
            }
            Spacer(Modifier.height(t.space4))
        }
    }
}

@Composable
private fun RemoteEntityRow(
    title: String,
    subtitle: String,
    state: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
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
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(p.bgGlass2),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = p.accentInk, modifier = Modifier.size(18.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = t.fontMD.copy(color = p.textHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = t.fontXS.copy(color = p.textLow), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (state.isNotBlank()) Text(
            state, style = t.fontXS.copy(color = p.textMid, fontWeight = FontWeight.Medium), maxLines = 1,
        )
    }
}
