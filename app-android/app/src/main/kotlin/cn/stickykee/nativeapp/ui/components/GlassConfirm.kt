package cn.stickykee.nativeapp.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.HyperStyle
import cn.stickykee.nativeapp.ui.theme.LocalPalette

// 确认弹层：scrim 遮罩 + 居中玻璃卡；点击遮罩等价 AlertDialog 的 onDismissRequest
@Composable
fun GlassConfirm(
    title: String,
    text: String,
    confirmText: String,
    dismissText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalPalette.current
    val t = DesignTokens
    // 确认框打开期间接管系统返回：按驳回处理，不穿透到外层页面退栈。
    BackHandler { onDismiss() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(p.scrim)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )

        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(t.space3)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = HyperStyle.shape(t.radiusSheet),
            contentPadding = t.space4,
            elevation = t.sheetElevation
        ) {
            SectionHeader(title = title)
            Text(
                text = text,
                style = t.fontMD.copy(color = p.textMid)
            )
            Spacer(modifier = Modifier.height(t.space3))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(t.space2)
            ) {
                SecondaryButton(
                    text = dismissText,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    fullWidth = false
                )
                PrimaryButton(
                    text = confirmText,
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    fullWidth = false
                )
            }
        }
    }
}
