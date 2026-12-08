package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset

/**
 * 全 app 统一背景：与登录页完全一致的对角渐变（washTop → washBottom），
 * 铺满整个窗口（含状态栏/手势区），内容层各自处理安全区。
 *
 * 约定：外壳在外层 Box 上铺一次 [appBackground]，各页 Scaffold 的 containerColor
 * 必须为透明（Color.Transparent），否则渐变会被页面底色盖掉。
 */
fun Modifier.appBackground(palette: Palette): Modifier =
    this.fillMaxSize().background(
        Brush.linearGradient(
            colors = listOf(palette.washTop, palette.washBottom),
            start = Offset.Zero,
            end = Offset.Infinite,
        )
    )
