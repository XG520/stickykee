package cn.stickykee.nativeapp.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.model.Addr
import cn.stickykee.nativeapp.common.model.ServerConfig
import cn.stickykee.nativeapp.common.server.ServerConfigRepository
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
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "配置服务器",
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(Modifier.height(32.dp))

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("服务器地址（如 http://192.168.0.66:18480）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
        }

        Button(
            onClick = {
                if (loading) return@Button
                val trimmed = url.trim().trimEnd('/')
                if (trimmed.isEmpty()) {
                    error = "请输入服务器地址"
                    return@Button
                }
                loading = true
                error = null
                scope.launch {
                    try {
                        val config = ServerConfig(
                            addresses = listOf(
                                Addr(id = "default", name = "默认", url = trimmed, type = "lan"),
                            ),
                            activeId = "default",
                        )
                        repo.saveConfig(config)
                        onConfigSaved(config)
                    } catch (e: Exception) {
                        error = "保存失败: ${e.message}"
                    } finally {
                        loading = false
                    }
                }
            },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp), strokeWidth = 2.dp)
            } else {
                Text("保存并连接")
            }
        }
    }
}
