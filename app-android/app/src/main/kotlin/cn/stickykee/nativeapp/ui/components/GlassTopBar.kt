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
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * HyperOS 顶栏：全局透明背景、无分隔线，17sp/500，高 48dp。
 * statusBarsPadding 保证 edge-to-edge 下标题不被状态栏遮挡。
 * 口径（真机验证）：Scaffold 只把状态栏 inset 计入内容区的 padding，不会下移 topBar 槽，
 * 所以处于 topBar 槽内的顶栏默认开启本 padding；只有当顶栏被嵌在另一层已让位的内容区里
 * （账本外壳的 tab 页、safeDrawingPadding 包裹的页面）才传 statusBarPadding = false，
 * 否则状态栏高度会被重复计入、标题上方多出一段空白。
 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    topAligned: Boolean = false,
    statusBarPadding: Boolean = true,
    navigationContent: @Composable () -> Unit = {},
    actionsContent: @Composable () -> Unit = {},
) {
    val p = LocalPalette.current
    val t = DesignTokens

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (statusBarPadding) Modifier.statusBarsPadding() else Modifier)
            .height(t.topBarHeight)
            .background(t.topBarBackground)
            .padding(horizontal = t.space3),
        verticalAlignment = if (topAligned) Alignment.Top else Alignment.CenterVertically,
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
