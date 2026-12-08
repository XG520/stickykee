package cn.stickykee.nativeapp.ui.login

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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.AuthApi
import cn.stickykee.nativeapp.common.model.UserSession
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassField
import cn.stickykee.nativeapp.ui.components.PrimaryButton
import cn.stickykee.nativeapp.ui.components.SectionHeader
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/**
 * 登录页：用户名 + 密码登录。
 * 事件回调中 suspend 调用用 rememberCoroutineScope + launch 封装（Compose 硬性规则）。
 */
@Composable
fun LoginScreen(
    onLoginSuccess: (UserSession) -> Unit,
    authApi: AuthApi,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(containerColor = p.bgBase) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = t.space3),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(text = "Sticky Kee 登录", style = t.fontXL.copy(color = p.textHi))

            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = t.space4) {
                SectionHeader(title = "账号")
                Spacer(modifier = Modifier.height(t.space2))
                GlassField(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "用户名",
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(t.space2))
                GlassField(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "密码",
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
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
                            imageVector = Icons.Filled.Info,
                            contentDescription = "错误",
                            tint = p.err,
                            modifier = Modifier.size(t.iconSize),
                        )
                        Text(text = error!!, style = t.fontSM.copy(color = p.err))
                    }
                    Spacer(modifier = Modifier.height(t.space2))
                }

                PrimaryButton(
                    text = "登录",
                    onClick = {
                        if (loading) return@PrimaryButton
                        loading = true
                        error = null
                        scope.launch {
                            try {
                                val session = authApi.login(username.trim(), password)
                                onLoginSuccess(session)
                            } catch (e: ApiException) {
                                error = e.message ?: "登录失败"
                            } catch (e: Exception) {
                                error = "网络错误: ${e.message}"
                            } finally {
                                loading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading && username.isNotBlank() && password.isNotBlank(),
                    loading = loading,
                )
            }
        }
    }
}
