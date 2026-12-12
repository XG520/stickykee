package cn.stickykee.nativeapp.ui.floorplan

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Nightlight
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.DisplayEntity
import cn.stickykee.nativeapp.common.model.FloorplanDomains
import cn.stickykee.nativeapp.common.model.FpRoom
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/** 原型里的房间 / 域色调（`--rt` / `--c`）换算成 Compose 颜色。 */
internal object FpTint {

    fun rgb(argb: Int): Color = Color(argb)

    /** 房间色调：按名称关键词（与几何房间色块同源）。 */
    fun room(name: String): Color = when {
        name.contains("厨") -> Color(0xFF82DCBE)
        name.contains("餐") -> Color(0xFFFFD166)
        name.contains("主") -> Color(0xFFA0BEFF)
        name.contains("次") || name.contains("卧") -> Color(0xFFBAAAFF)
        name.contains("客") -> Color(0xFFFFB46B)
        name.contains("卫") || name.contains("浴") -> Color(0xFF78CDF0)
        name.contains("阳") -> Color(0xFF96D296)
        else -> Color(0xFFB0C6D6)
    }

    fun domain(domain: String): Color = Color(0xFF000000.toInt() or FloorplanDomains.color(domain))
}

/** 无波纹点击（项目口径：状态层替代 ripple）。 */
@Composable
internal fun Modifier.fpClick(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this.clickable(
        interactionSource = interaction,
        indication = null,
        onClick = onClick,
    )
}

/** 卡片底：房间 / 域色调径向渐变 + 玻璃线性渐变（对齐原型 `.room-card`）。 */
@Composable
internal fun tintedCardBrush(tint: Color, strong: Boolean = false): Brush {
    val p = LocalPalette.current
    val a = if (strong) 0.26f else 0.16f
    return Brush.verticalGradient(
        listOf(tint.copy(alpha = a), p.bgGlass2),
    )
}

/* ===================== 概览面板 ===================== */

/** 概览：标题 + 全开/关灯 + 房间卡横滑 + 快捷场景横滑。 */
@Composable
fun FloorplanOverviewSheet(
    devices: List<FpDeviceState>,
    rooms: List<FpRoom>,
    focusRoomId: String?,
    scenes: List<DisplayEntity>,
    onFocusRoom: (String) -> Unit,
    onAllOn: () -> Unit,
    onAllOff: () -> Unit,
    onScene: (DisplayEntity) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val running = devices.count { it.on }
    val roomList = rooms.filter { r -> devices.any { it.doc.roomId == r.id } }
    val scroll = rememberScrollState()

    Column(modifier = modifier.padding(horizontal = 18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "全屋概览",
                    style = t.fontLG.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                    color = p.textHi,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "$running 台运行 · 共 ${devices.size} 台",
                    style = t.fontXS.copy(fontSize = 11.5.sp),
                    color = p.textMid,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FpActionButton("全开", Icons.Rounded.WbSunny, primary = false, onClick = onAllOn)
                FpActionButton("关灯", Icons.Rounded.PowerSettingsNew, primary = true, onClick = onAllOff)
            }
        }

        Spacer(Modifier.height(13.dp))

        if (roomList.isEmpty()) {
            // 空态引导（设计 §8）：文档还没标注设备时，不摆空房间卡，直接给编辑入口。
            val hintShape = HyperStyle.shape(18.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(hintShape)
                    .background(p.bgGlass2)
                    .border(BorderStroke(0.8.dp, p.hairline), hintShape)
                    .fpClick(onEdit)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(HyperStyle.shape(9.dp))
                        .background(FpTint.room("客").copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.TouchApp,
                        contentDescription = null,
                        tint = FpTint.room("客"),
                        modifier = Modifier.size(15.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "还没有在户型上放设备",
                        style = t.fontSM.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = p.textHi,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "去网页端把设备拖到平面图上，这里就会出现可直控的浮标",
                        style = t.fontXS.copy(fontSize = 10.5.sp),
                        color = p.textMid,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = p.textLow,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            roomList.forEach { room ->
                val (on, total) = FloorplanDevices.roomStats(devices, room.id)
                RoomCard(
                    name = room.name,
                    onCount = on,
                    total = total,
                    selected = focusRoomId == room.id,
                    onClick = { onFocusRoom(room.id) },
                )
            }
        }

        SecTitle(title = "快捷场景", hint = "点一下，全屋联动")

        val sceneScroll = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(sceneScroll),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val cards = scenes.take(6)
            if (cards.isEmpty()) {
                SceneCard("观影模式", "灯光 10% · 窗帘关闭", 0xFFFFB078L, Icons.Rounded.Movie) {}
                SceneCard("晚安模式", "全屋关灯 · 门锁上锁", 0xFF8CA0FFL, Icons.Rounded.Nightlight) {}
                SceneCard("回家模式", "客厅灯 · 空调 26°C", 0xFF78D7AAL, Icons.Rounded.LightMode) {}
            } else {
                val tints = listOf(0xFFFFB078L, 0xFF8CA0FFL, 0xFF78D7AAL, 0xFF7EE0C0L, 0xFFFFD166L, 0xFFB0C6D6L)
                cards.forEachIndexed { i, s ->
                    val icon = when (i % 3) {
                        0 -> Icons.Rounded.Movie
                        1 -> Icons.Rounded.Nightlight
                        else -> Icons.Rounded.LightMode
                    }
                    SceneCard(
                        title = s.friendlyName.ifBlank { s.entityId },
                        subtitle = if (s.state == "on") "已激活 · 点击执行" else "点击执行",
                        argb = tints[i % tints.size],
                        icon = icon,
                    ) { onScene(s) }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "长按浮标可直接开关 · 点房间卡聚焦镜头",
            style = t.fontXS.copy(fontSize = 10.5.sp),
            color = p.textLow,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun FpActionButton(
    text: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val shape = HyperStyle.shape(12.dp)
    val fg = if (primary) Color(0xFF14100A) else p.textMid
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(
                if (primary) Brush.linearGradient(listOf(Color(0xFFFFD9A3), Color(0xFFFFAB5E)))
                else Brush.linearGradient(listOf(p.bgGlass2, p.bgGlass2)),
            )
            .then(if (primary) Modifier else Modifier.border(BorderStroke(0.8.dp, p.hairline), shape))
            .fpClick(onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = text, tint = fg, modifier = Modifier.size(14.dp))
            Text(
                text = text,
                style = t.fontXS.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                color = fg,
            )
        }
    }
}

/** 房间卡：色调图标块 + 名称 + `N 开` 徽章 + 分段状态条 + 台数。 */
@Composable
private fun RoomCard(
    name: String,
    onCount: Int,
    total: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val tint = FpTint.room(name)
    val shape = HyperStyle.shape(18.dp)
    val segs = total.coerceIn(1, 6)
    Column(
        modifier = Modifier
            .width(132.dp)
            .height(94.dp)
            .clip(shape)
            .background(tintedCardBrush(tint, strong = selected))
            .border(
                BorderStroke(
                    if (selected) 1.dp else 0.8.dp,
                    if (selected) tint.copy(alpha = 0.62f) else p.hairline,
                ),
                shape,
            )
            .fpClick(onClick)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(HyperStyle.shape(8.dp))
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = FpIcons.room(name),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp),
                )
            }
            Spacer(Modifier.width(7.dp))
            Text(
                text = name,
                style = t.fontSM.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(HyperStyle.shape(6.dp))
                    .background(tint.copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (onCount > 0) "$onCount 开" else "全关",
                    style = t.fontXS.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                    color = tint,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 7.dp, bottom = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            repeat(segs) { i ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (i < onCount.coerceAtMost(segs)) tint.copy(alpha = 0.95f)
                            else p.hairline,
                        ),
                )
            }
        }

        Text(
            text = "$total 台设备",
            style = t.fontXS.copy(fontSize = 10.sp),
            color = p.textLow,
        )
    }
}

@Composable
private fun SecTitle(title: String, hint: String) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = t.fontXS.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
            color = p.textLow,
        )
        Text(
            text = hint,
            style = t.fontXS.copy(fontSize = 10.5.sp),
            color = p.textLow.copy(alpha = 0.75f),
        )
    }
}

/** 场景卡：彩色图标块 + 标题 + 副文案 + 右下 chevron。 */
@Composable
private fun SceneCard(
    title: String,
    subtitle: String,
    argb: Long,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val tint = Color(argb)
    val shape = HyperStyle.shape(17.dp)
    Column(
        modifier = Modifier
            .width(146.dp)
            .height(92.dp)
            .clip(shape)
            .background(tintedCardBrush(tint))
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            .fpClick(onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(HyperStyle.shape(9.dp))
                .background(tint.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = t.fontSM.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = t.fontXS.copy(fontSize = 10.sp),
                    color = p.textMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = tint.copy(alpha = 0.9f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/* ===================== 面板容器 ===================== */

/** 顶部把手。 */
@Composable
fun FpSheetHandle(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(p.hairline),
        )
    }
}

/** 极简条自身的自然高度：8+4+6 的横条区 + 44dp 状态行（不含系统手势条留白）。 */
val FpSheetMiniHeight = 62.dp

/** 面板容器：顶部 28dp 圆弧 + 玻璃底（跟随深浅主题）。 */
@Composable
fun FpSheetSurface(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    // 高度由调用方用 animateDpAsState 连续补间（见 FpSheetSurface 调用点），
    // 内容底部对齐（贴屏幕底），收起时看起来就是面板整体往下收。
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(p.bgGlass1, p.cardBg)))
            .border(BorderStroke(0.8.dp, p.hairline), shape)
            // 全面屏手势条留白：面板贴屏幕底时内容不被系统条压住（极简态尤其明显）
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.Bottom,
        content = content,
    )
}

/** 展开态面板头：只保留中间那根横条，点它（或点这条 34dp 带）收成极简条。 */
@Composable
fun FpSheetHeader(onCollapse: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .fpClick(onCollapse),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(p.hairline),
        )
    }
}

/** 极简态：一根横条 + 一行状态，点整条回到完整面板（不额外加按钮）。 */
@Composable
fun FpSheetMiniBar(running: Int, total: Int, onExpand: () -> Unit) {
    val p = LocalPalette.current
    val t = DesignTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fpClick(onExpand),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(p.hairline),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(start = 20.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (running > 0) p.ok else p.textLow),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "$running 台运行",
                style = t.fontSM.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = p.textHi,
            )
            Text(
                text = " · 共 $total 台",
                style = t.fontXS,
                color = p.textLow,
            )
        }
    }
}

