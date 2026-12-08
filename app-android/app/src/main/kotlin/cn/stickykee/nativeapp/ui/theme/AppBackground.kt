package cn.stickykee.nativeapp.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush

/**
 * 全 app 统一背景：顶部暖黄头条 → 中部过渡 → 页面底色（washTop → washMid → washBottom）。
 * 铺满整个窗口（含状态栏/手势区），内容层各自处理安全区。
 *
 * 约定：外壳在外层 Box 上铺一次 [appBackground]，各页 Scaffold 的 containerColor
 * 必须为透明（Color.Transparent），否则渐变会被页面底色盖掉。
 */
fun Modifier.appBackground(palette: Palette): Modifier =
    this.fillMaxSize().background(
        Brush.verticalGradient(
            0.0f to palette.washTop,
            0.32f to palette.washTop,
            0.58f to palette.washMid,
            1.0f to palette.washBottom,
        )
    )
