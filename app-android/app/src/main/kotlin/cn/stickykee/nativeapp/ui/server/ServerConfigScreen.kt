package cn.stickykee.nativeapp.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import cn.stickykee.nativeapp.common.model.Addr
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.model.activeAddr
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/**
 * 服务器配置页：首启或切换服务器时填写根地址。
 * 保存后回调 onConfigSaved，由主 Activity 进入登录流程。
 */
@Composable
fun ServerConfigScreen(
    onConfigSaved: (ServerConfig) -> Unit,
    repo: ServerConfigRepository,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // 回填已保存的地址（登出后重新配置时不该是空框）
    LaunchedEffect(repo) {
        val act = repo.loadConfig().activeAddr()
        if (act != null) url = act.url
    }

    Scaffold(containerColor = Color.Transparent) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = t.space3),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(text = "配置服务器", style = t.fontXL.copy(color = p.textHi))

            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = t.space4) {
                SectionHeader(title = "服务器地址")
                Spacer(modifier = Modifier.height(t.space2))
                GlassField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = "如 http://192.168.0.66:18480",
                    modifier = Modifier.fillMaxWidth(),
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                )
                Spacer(modifier = Modifier.height(t.space2))

                if (error != null) {
                    // 状态双线索：图标 + 文字
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(t.space1),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "错误",
                            tint = p.err,
                            modifier = Modifier.size(t.iconSize),
                        )
                        Text(text = error!!, style = t.fontSM.copy(color = p.err))
                    }
                    Spacer(modifier = Modifier.height(t.space2))
                }

                PrimaryButton(
                    text = "保存并连接",
                    onClick = {
                        if (loading) return@PrimaryButton
                        val trimmed = url.trim().trimEnd('/')
                        if (trimmed.isEmpty()) {
                            error = "请输入服务器地址"
                            return@PrimaryButton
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
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading,
                    loading = loading,
                )
            }
        }
    }
}
