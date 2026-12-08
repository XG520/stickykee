package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

// 表单弹层：scrim 遮罩 + 底部玻璃面板；点击遮罩关闭（等价 ModalBottomSheet 的 onDismissRequest）
@Composable
fun GlassSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val p = LocalPalette.current
    val t = DesignTokens

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(p.scrim)
            .safeDrawingPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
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
                .fillMaxWidth()
                .padding(horizontal = t.space3, vertical = t.space2)
                // 消费卡片自身区域的触摸，避免点击卡片内空白穿透到下方遮罩而误关
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(t.radiusSheet),
            contentPadding = t.space4
        ) {
            SectionHeader(title = title)
            content()
        }
    }
}
