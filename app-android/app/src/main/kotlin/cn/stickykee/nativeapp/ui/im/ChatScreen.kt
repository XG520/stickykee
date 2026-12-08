package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Call
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Message
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.MessageBubble
import cn.stickykee.nativeapp.ui.components.SearchField
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    api: ImApi,
    currentUser: String,
    otherUser: String,
    onBack: () -> Unit,
    onStartCall: (String) -> Unit = {},
) {
    val t = DesignTokens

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

    Column(modifier = Modifier.fillMaxSize()) {
        GlassTopBar(
            title = otherUser,
            navigationContent = {
                IconButtonSlot(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                )
            },
            actionsContent = {
                IconButtonSlot(
                    icon = Icons.Outlined.Call,
                    contentDescription = "语音通话",
                    onClick = { onStartCall(otherUser) },
                )
            },
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(t.space0),
        ) {
            items(messages.value, key = { it.id }) { message ->
                val isSelf = message.from == currentUser
                val timeStr = message.createdAt.take(10)
                if (message.status == "recalled") {
                    MessageBubble(text = "消息已撤回", mine = isSelf, time = timeStr)
                } else {
                    val content = when (message.type) {
                        "text" -> message.content
                        "image" -> "[图片]"
                        "audio" -> "[语音]"
                        else -> message.content
                    }
                    MessageBubble(text = content, mine = isSelf, time = timeStr)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = t.space3, vertical = t.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchField(
                value = input.value,
                onValueChange = { input.value = it },
                placeholder = "消息",
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Spacer(modifier = Modifier.width(t.space2))
            IconButtonSlot(
                icon = Icons.AutoMirrored.Outlined.Send,
                contentDescription = "发送",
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
                },
            )
        }
    }
}
