package cn.stickykee.nativeapp.ui.finance

import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import cn.stickykee.nativeapp.service.FinanceAutoPrefs
import cn.stickykee.nativeapp.service.FinanceAutoUploader
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.GlassToggle
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SecondaryButton
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.components.StatTile
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette





/**
 * 自动记账设置页（S2）：微信/支付宝支付通知监听 → 队列 → 后台上传。
 * 真正能否收到通知取决于系统「通知使用权」，此处提供一键跳转。
 */
@Composable
fun AutoFinanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(FinanceAutoPrefs.isEnabled(context)) }
    var pending by remember { mutableIntStateOf(FinanceAutoUploader.pendingCount(context)) }
    val p = LocalPalette.current
    val t = DesignTokens

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "自动记账",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                SectionHeader(title = "监听支付通知")
                Text(
                    text = "识别微信 / 支付宝的支付成功通知，自动生成账目",
                    style = t.fontMD.copy(color = p.textMid),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "启用状态",
                        style = t.fontMD.copy(color = p.textHi),
                    )
                    GlassToggle(
                        checked = enabled,
                        onCheckedChange = {
                            enabled = it
                            FinanceAutoPrefs.setEnabled(context, it)
                        },
                    )
                }
                StatTile(
                    label = "待上传通知",
                    value = "$pending 条",
                    sub = null,
                    valueColor = p.textHi,
                )
                SecondaryButton(
                    text = "清空待上传队列",
                    onClick = {
                        FinanceAutoUploader.clear(context)
                        pending = 0
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = true,
                    loading = false,
                    fullWidth = true,
                )
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                SectionHeader(title = "系统权限")
                Text(
                    text = "需要授予「通知使用权」，否则应用无法读取支付通知。",
                    style = t.fontMD.copy(color = p.textMid),
                )
                PrimaryButton(
                    text = "打开通知使用权设置",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = true,
                    loading = false,
                    fullWidth = true,
                )
            }
        }
    }
}