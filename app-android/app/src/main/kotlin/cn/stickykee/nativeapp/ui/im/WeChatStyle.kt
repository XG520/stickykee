package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 微信布局专用视觉口径。
 *
 * 布局严格对齐微信（会话行 / 左右气泡 / 底部输入栏），配色跟随项目主题明暗：
 * 浅色用微信经典 #EDEDED 聊天背景 + #95EC69 自己气泡，深色做等价降亮处理，
 * 避免在系统深色主题下出现刺眼白块。
 */
data class WeChatPalette(
    val bar: Color,
    val listBg: Color,
    val chatBg: Color,
    val bubbleIn: Color,
    val bubbleOut: Color,
    val bubbleInInk: Color,
    val bubbleOutInk: Color,
    val title: Color,
    val summary: Color,
    val time: Color,
    val hint: Color,
    val divider: Color,
    val inputBg: Color,
    val icon: Color,
    val unread: Color,
    val green: Color,
    val avatarPalette: List<Color>,
)

private val avatarLight = listOf(
    Color(0xFF5B8DEF), Color(0xFFE8A33D), Color(0xFF4FB477), Color(0xFFE0685C),
    Color(0xFF9B7BD8), Color(0xFF3FB8C4), Color(0xFFD2709B), Color(0xFF7A8B99),
)
private val avatarDark = listOf(
    Color(0xFF4A72C4), Color(0xFFC98A32), Color(0xFF3E9962), Color(0xFFC25A50),
    Color(0xFF8367B8), Color(0xFF349AA4), Color(0xFFB45E84), Color(0xFF66737F),
)

@Composable
fun weChatPalette(): WeChatPalette {
    val p = LocalPalette.current
    val dark = p.bgBase.luminance() < 0.5f
    return if (dark) {
        WeChatPalette(
            bar = Color(0xFF1E1E20),
            listBg = Color(0xFF161618),
            chatBg = Color(0xFF111113),
            bubbleIn = Color(0xFF2A2A2D),
            bubbleOut = Color(0xFF3E6B42),
            bubbleInInk = p.textHi,
            bubbleOutInk = Color(0xFFF2F3F4),
            title = p.textHi,
            summary = p.textMid,
            time = p.textLow,
            hint = p.textLow,
            divider = p.divider,
            inputBg = Color(0xFF2A2A2D),
            icon = p.textMid,
            unread = Color(0xFFFA5151),
            green = Color(0xFF07C160),
            avatarPalette = avatarDark,
        )
    } else {
        WeChatPalette(
            bar = Color(0xFFF7F7F7),
            listBg = Color(0xFFFFFFFF),
            chatBg = Color(0xFFEDEDED),
            bubbleIn = Color(0xFFFFFFFF),
            bubbleOut = Color(0xFF95EC69),
            bubbleInInk = Color(0xFF191A1C),
            bubbleOutInk = Color(0xFF191A1C),
            title = Color(0xFF191A1C),
            summary = Color(0xFF999999),
            time = Color(0xFFB2B2B2),
            hint = Color(0xFFB2B2B2),
            divider = Color(0xFFE5E5E5),
            inputBg = Color(0xFFFFFFFF),
            icon = Color(0xFF4A4A4A),
            unread = Color(0xFFFA5151),
            green = Color(0xFF07C160),
            avatarPalette = avatarLight,
        )
    }
}

/** 头像统一形状：圆角方块。`WeChatAvatar` 与 `UserAvatar` 共用同一个形状源，避免同一组件两种形状。 */
val avatarShape: Shape = RoundedCornerShape(6.dp)

/** 按用户名稳定取色：首字符 + 长度做种子（仅靠 hashCode 时短用户名常落在同一个色位）。 */
fun avatarColor(name: String, c: WeChatPalette): Color {
    val seed = (name.firstOrNull()?.code ?: 0) + name.length * 7
    return c.avatarPalette[java.lang.Math.floorMod(seed, c.avatarPalette.size)]
}

/** 微信默认头像：按用户名稳定取色 + 首字符，圆角方形。 */
@Composable
fun WeChatAvatar(name: String, size: Dp, modifier: Modifier = Modifier) {
    val label = name.trim().take(1).ifEmpty { "?" }
    Box(
        modifier = modifier
            .size(size)
            .clip(avatarShape)
            .background(avatarColor(name, weChatPalette())),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = (size.value * 0.42f).sp,
            fontWeight = FontWeight.W600,
        )
    }
}

/**
 * 微信气泡形状：圆角矩形 + 头像侧的小尖角。
 * 用单个 Path 组合，避免额外 Box 旋转造成拼接缝隙。
 */
class ChatBubbleShape(
    private val mine: Boolean,
    private val corner: Dp = 6.dp,
    private val tail: Dp = 8.dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val c = with(density) { corner.toPx() }
        val t = with(density) { tail.toPx() }
        val left = if (mine) 0f else t
        val right = if (mine) size.width - t else size.width
        val y = (size.height * 0.30f).coerceAtLeast(c + t * 0.6f)
        // 本体与尖角分别成路径再求并集：直接在同一 Path 里 append 时两个子路径绕向相反，
        // NonZero 填充规则会在重叠处相互抵消，气泡根部露出一块背景色缺口（视觉上的「白斑」）。
        val body = Path().apply {
            addRoundRect(
                RoundRect(left = left, top = 0f, right = right, bottom = size.height, radiusX = c, radiusY = c)
            )
        }
        val baseX = if (mine) right - c else left + c
        val tipX = if (mine) size.width else 0f
        val arrow = Path().apply {
            moveTo(baseX, y - t * 0.55f)
            lineTo(tipX, y - t * 0.15f)
            lineTo(baseX, y + t * 0.75f)
            close()
        }
        val path = Path().apply { op(body, arrow, PathOperation.Union) }
        return Outline.Generic(path)
    }
}

/** 会话列表的消息摘要：把非文本类型转成微信风格的方括号占位。 */
fun conversationPreview(type: String, content: String, status: String): String = when {
    status == "recalled" -> "消息已撤回"
    type == "image" -> "[图片]"
    type == "audio" -> "[语音]"
    type == "share" -> "[卡片]"
    type == "device" -> "[设备]"
    type == "call" -> "[通话]"
    else -> content
}

/** 聊天气泡里的正文：非文本类型同样转成占位，避免把空 content 渲染成空气泡。 */
fun messageBody(type: String, content: String): String = when (type) {
    "image" -> "[图片]"
    "audio" -> "[语音]"
    "share" -> "[共享卡片]"
    "device" -> "[设备消息]"
    else -> content.ifBlank { " " }
}

/** 面向用户的错误文案，不把加密 / 解析技术细节直接抛到界面上。 */
fun Throwable.imErrorMessage(): String = when (this) {
    is ApiException.Unauthorized -> "登录已失效，请重新登录"
    is ApiException.Network -> "网络连接失败，请检查网络"
    is ApiException.Server -> if (httpStatus >= 500) "服务暂时不可用，请稍后重试" else "加载失败，请重试"
    else -> "加载失败，请重试"
}
