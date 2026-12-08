package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 平面玻璃顶栏：底边 hairline 表达材质边界，不用 TopAppBar。
 * statusBarsPadding 保证 edge-to-edge 下标题不被状态栏遮挡。
 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    navigationContent: @Composable () -> Unit = {},
    actionsContent: @Composable () -> Unit = {},
) {
    val p = LocalPalette.current
    val t = DesignTokens

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(t.minTouch)
            .background(p.bgGlass1)
            .drawBehind {
                val linePx = t.strokeWidth.toPx()
                val y = size.height - linePx / 2f
                drawLine(p.hairline, Offset(0f, y), Offset(size.width, y), linePx)
            }
            .padding(horizontal = t.space3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        navigationContent()
        Text(
            text = title,
            style = t.fontLG.copy(color = p.textHi),
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(start = t.space2),
        )
        actionsContent()
    }
}
