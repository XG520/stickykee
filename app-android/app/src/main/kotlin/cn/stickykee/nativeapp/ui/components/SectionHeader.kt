package cn.stickykee.nativeapp.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

/**
 * 区块标题行：左侧标题 + 右侧操作槽位。
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionContent: @Composable () -> Unit = {}
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier
            .padding(top = DesignTokens.space3),
    ) {
        Text(
            text = title,
            style = DesignTokens.fontLG,
            color = p.textHi,
            modifier = Modifier.weight(1f),
        )
        if (actionContent != {}) {
            Spacer(modifier = Modifier.width(DesignTokens.space2))
            actionContent()
        }
    }
}