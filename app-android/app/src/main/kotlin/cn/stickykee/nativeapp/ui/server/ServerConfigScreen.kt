package cn.stickykee.nativeapp.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.Addr
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkPage
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/**
 * 服务器配置页（v2）：首启或切换服务器时填写根地址。
 * 保存后回调 onConfigSaved，由主 Activity 进入登录流程；保存逻辑与地址 id 复用规则保持不变。
 */
@Composable
fun ServerConfigScreen(
    onConfigSaved: (ServerConfig) -> Unit,
    repo: ServerConfigRepository,
) {
    val p = LocalPalette.current
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(repo) {
        val act = repo.loadConfig().activeAddr()
        if (act != null) url = act.url
    }

    SkPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Sk.pageH),
        ) {
            Spacer(Modifier.height(28.dp))
            SkIconBadge(icon = Icons.Rounded.CloudQueue, tone = p.accentInk, size = 56.dp, glyphSize = 26.dp)
            Spacer(Modifier.height(18.dp))
            Text(text = "配置服务器", style = SkType.display, color = p.textHi)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "填入 StickyKee 服务端的根地址，客户端会从这个地址读取实例、设备与账本数据。",
                style = SkType.sub,
                color = p.textMid,
            )
            Spacer(Modifier.height(24.dp))
            SkSurface(elevation = 12.dp) {
                SkField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = "http://192.168.0.66:18480",
                    label = "服务器地址",
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                )
                if (error != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "错误",
                            tint = p.err,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(text = error!!, style = SkType.sub, color = p.err)
                    }
                }
                Spacer(Modifier.height(18.dp))
                SkButton(
                    text = "保存并连接",
                    onClick = {
                        if (loading) return@SkButton
                        val trimmed = url.trim().trimEnd('/')
                        if (trimmed.isEmpty()) {
                            error = "请输入服务器地址"
                            return@SkButton
                        }
                        loading = true
                        error = null
                        scope.launch {
                            try {
                                val cur = repo.loadConfig()
                                // 凭据按地址 id 加密存储（cred:<addrId>）：同一地址必须复用原 id，
                                // 否则换 id 后之前记住的账号密码就查不到了
                                val existing = cur.addresses.firstOrNull { it.url.trimEnd('/') == trimmed }
                                val addr = existing?.copy(url = trimmed) ?: Addr(
                                    id = "a" + System.currentTimeMillis().toString(36),
                                    name = "默认",
                                    url = trimmed,
                                    type = "lan",
                                )
                                val addresses = if (existing != null) {
                                    cur.addresses.map { if (it.id == addr.id) addr else it }
                                } else {
                                    cur.addresses + addr
                                }
                                val config = cur.copy(addresses = addresses, activeId = addr.id)
                                repo.saveConfig(config)
                                onConfigSaved(config)
                            } catch (e: Exception) {
                                error = "保存失败: ${e.message}"
                            } finally {
                                loading = false
                            }
                        }
                    },
                    loading = loading,
                    enabled = !loading,
                )
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = "地址通常形如 http://主机:18480，局域网与远程地址可以分别添加",
                    style = SkType.sub,
                    color = p.textLow,
                )
            }
        }
    }
}
