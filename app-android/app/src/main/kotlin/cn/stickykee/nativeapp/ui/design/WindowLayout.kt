package cn.stickykee.nativeapp.ui.design

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 窗口形态分档（对齐 Android 窗口尺寸类别）：
 * - Compact：手机竖屏（<600dp）
 * - Medium：手机横屏 / 小平板（600–839dp）
 * - Expanded：平板横屏（≥840dp）
 */
enum class WindowForm { Compact, Medium, Expanded }

/**
 * 当前窗口可用的布局信息。
 * 所有"横屏要不要换排布"的判断都从这里取，避免各处自己读 LocalConfiguration
 * （配置变化时读法不一致，横竖屏切换会出现有的组件重排、有的不重排）。
 */
data class WindowLayout(
    val width: Dp,
    val height: Dp,
    val form: WindowForm,
) {
    /** 宽大于高：横屏（含平板横向） */
    val isLandscape: Boolean get() = width > height

    /** 有横向余量：单列内容应限宽居中，而不是通栏拉满 */
    val isWide: Boolean get() = form != WindowForm.Compact

    /** 内容列最大宽度：竖屏不限（Infinity 由调用方判断），平板横屏收成一列阅读宽度 */
    val contentMaxWidth: Dp
        get() = when (form) {
            WindowForm.Compact -> Dp.Unspecified
            WindowForm.Medium -> 640.dp
            WindowForm.Expanded -> 860.dp
        }
}

private val DefaultLayout = WindowLayout(411.dp, 891.dp, WindowForm.Compact)

val LocalWindowLayout = compositionLocalOf { DefaultLayout }

/**
 * 根容器：把窗口尺寸算一次下发给全树。放在 NavGraph 最外层，
 * 登录页与外壳各页共用同一份判断。
 */
@Composable
fun ProvideWindowLayout(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        val form = when {
            w >= 840.dp -> WindowForm.Expanded
            w >= 600.dp -> WindowForm.Medium
            else -> WindowForm.Compact
        }
        CompositionLocalProvider(
            LocalWindowLayout provides WindowLayout(w, h, form),
            content = content,
        )
    }
}

/** 便捷读取 */
val windowLayout: WindowLayout
    @Composable @ReadOnlyComposable
    get() = LocalWindowLayout.current
