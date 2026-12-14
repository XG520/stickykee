package cn.stickykee.nativeapp.ui.card

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.RemoteKey

/**
 * 遥控器卡片本体：原生 Compose 网格按键，逐键绑定实体与服务。
 * 纯矢量图标 + 主题画布配色，无 WebView / 前端资源。
 */
@Composable
fun RemoteControlView(
    keys: List<RemoteKey>,
    canvas: CardCanvas,
    modifier: Modifier = Modifier,
    onKey: (RemoteKey) -> Unit = {},
) {
    fun byId(id: String): RemoteKey? = keys.firstOrNull { it.key == id }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 顶部功能键：两行三列
        RemoteRow(
            listOfNotNull(byId("power"), byId("menu"), byId("tasks")),
            canvas, Modifier.weight(1f), onKey,
        )
        RemoteRow(
            listOfNotNull(byId("back"), byId("home"), byId("center")),
            canvas, Modifier.weight(1f), onKey,
        )
        // 方向盘
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1.15f)) {
            RemoteRow(listOfNotNull(byId("up")), canvas, Modifier.weight(1f), onKey, centerSingle = true)
            RemoteRow(
                listOfNotNull(byId("left"), byId("ok"), byId("right")),
                canvas, Modifier.weight(1f), onKey,
            )
            RemoteRow(listOfNotNull(byId("down")), canvas, Modifier.weight(1f), onKey, centerSingle = true)
        }
        // 底部：亮度 / 音量 / 静音 / 语音助手
        RemoteRow(
            listOfNotNull(byId("brightness_down"), byId("brightness_up"), byId("volume_down")),
            canvas, Modifier.weight(1f), onKey,
        )
        RemoteRow(
            listOfNotNull(byId("volume_up"), byId("mute"), byId("focus")),
            canvas, Modifier.weight(1f), onKey,
        )
    }
}

@Composable
private fun RemoteRow(
    row: List<RemoteKey>,
    canvas: CardCanvas,
    modifier: Modifier,
    onKey: (RemoteKey) -> Unit,
    centerSingle: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (centerSingle && row.size == 1) {
            Box(Modifier.weight(1f))
            RemoteButton(row.first(), canvas, Modifier.weight(1f), onKey)
            Box(Modifier.weight(1f))
        } else {
            row.forEach { k ->
                RemoteButton(k, canvas, Modifier.weight(1f), onKey)
            }
        }
    }
}

@Composable
private fun RemoteButton(
    key: RemoteKey,
    canvas: CardCanvas,
    modifier: Modifier,
    onKey: (RemoteKey) -> Unit,
) {
    val def = remoteKeyDef(key.key)
    val bound = key.entity.isNotBlank()
    val accent = def.accent
    val bg = if (accent) canvas.accent else canvas.iconBg
    val tint = if (accent) canvas.iconInk else canvas.mid
    val labelColor = if (accent) canvas.iconInk else canvas.head

    Box(
        modifier = modifier
            .aspectRatio(1.55f)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, canvas.line, RoundedCornerShape(12.dp))
            .clickable(enabled = bound) { onKey(key) }
            .alpha(if (bound) 1f else 0.5f)
            .padding(horizontal = 4.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = def.icon,
                contentDescription = key.label.ifBlank { def.label },
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = key.label.ifBlank { def.label },
                color = labelColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
