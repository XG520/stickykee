package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Message
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    api: ImApi,
    currentUser: String,
    otherUser: String,
    onBack: () -> Unit,
    onStartCall: (String) -> Unit = {},
) {
    // 消息列表状态
    val messages = remember { mutableStateOf<List<Message>>(emptyList()) }
    // 输入框状态
    val input = remember { mutableStateOf("") }
    // 协程作用域
    val scope = rememberCoroutineScope()
    // 列表滚动状态
    val listState = remember { LazyListState() }

    // 拉取历史消息
    LaunchedEffect(otherUser) {
        messages.value = api.history(otherUser)
    }

    // 新消息后滚动到底部
    LaunchedEffect(messages.value.size) {
        if (messages.value.isNotEmpty()) {
            listState.animateScrollToItem(messages.value.size - 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(otherUser) },
                navigationIcon = {
                    // 返回按钮
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // 语音通话入口（Opus-over-WS，与 Web 端互通）
                    IconButton(onClick = { onStartCall(otherUser) }) {
                        Icon(Icons.Filled.Call, contentDescription = "语音通话")
                    }
                }
            )
        },
        bottomBar = {
            // 底部输入栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 单行输入框
                OutlinedTextField(
                    value = input.value,
                    onValueChange = { input.value = it },
                    label = { Text("消息") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                // 发送按钮
                IconButton(
                    onClick = {
                        val text = input.value
                        if (text.isNotBlank()) {
                            scope.launch {
                                api.sendText(otherUser, text)
                                input.value = ""
                                // 发送成功后重新拉取（服务端返回加密信封中的消息 id，不含完整消息体）
                                messages.value = api.history(otherUser)
                            }
                        }
                    }
                ) {
                    Icon(Icons.Filled.Send, contentDescription = "发送")
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            items(messages.value, key = { it.id }) { message ->
                // 自己发的右对齐
                val isSelf = message.from == currentUser
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = if (isSelf) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (message.status == "recalled") {
                        // 撤回消息灰色
                        Text("消息已撤回", color = Color.Gray)
                    } else {
                        // 根据类型显示内容
                        val content = when (message.type) {
                            "text" -> message.content
                            "image" -> "[图片]"
                            "audio" -> "[语音]"
                            else -> message.content
                        }
                        Text(content)
                    }
                }
            }
        }
    }
}