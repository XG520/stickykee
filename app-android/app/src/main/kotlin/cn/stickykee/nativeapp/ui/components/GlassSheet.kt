package cn.stickykee.nativeapp.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import cn.stickykee.nativeapp.ui.design.LocalWindowLayout
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette

// 表单弹层：scrim 遮罩 + 底部玻璃面板；点击遮罩关闭（等价 ModalBottomSheet 的 onDismissRequest）
@Composable
fun GlassSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    scrollableContent: Boolean = false,
    // 可选自定义头部：传入后替换默认的 SectionHeader(title)，用于带副标题/关闭按钮的表单弹层
    headerContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val p = LocalPalette.current
    val t = DesignTokens
    // 弹层打开期间接管系统返回：先关闭弹层，不穿透到外层页面退栈。
    BackHandler { onDismissRequest() }
    // 横屏/平板：底部抽屉贴底会让内容被压成一条窄带，改为居中的浮动面板（更接近平板应用的弹窗）
    val wide = LocalWindowLayout.current.isLandscape

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(p.scrim)
            .safeDrawingPadding(),
        contentAlignment = if (wide) Alignment.Center else Alignment.BottomCenter
    ) {
        val maxSheetHeight = maxHeight * 0.92f

        // 遮罩区域：点击即关闭
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                )
        )

        GlassCard(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .then(if (scrollableContent) Modifier.heightIn(max = maxSheetHeight) else Modifier)
                .padding(horizontal = t.space3, vertical = t.space2)
                // 消费卡片自身区域的触摸，避免点击卡片内空白穿透到下方遮罩而误关
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = HyperStyle.shape(t.radiusSheet),
            contentPadding = t.space4,
            opaqueSurface = true,
            elevation = t.sheetElevation,
        ) {
            val header: @Composable () -> Unit = headerContent ?: { SectionHeader(title = title) }
            if (scrollableContent) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    header()
                    content()
                }
            } else {
                header()
                content()
            }
        }
    }
}
