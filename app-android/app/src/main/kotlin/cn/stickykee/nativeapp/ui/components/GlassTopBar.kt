package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 顶栏：透明底，直接落在家居背景的暖黄渐变上（参考 App 的黄色头图区）。
 * 不加分隔线、不加底色，避免在黄底上出现白条；statusBarsPadding 保证 edge-to-edge 不被状态栏遮挡。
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
            .height(t.rowHeight)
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
