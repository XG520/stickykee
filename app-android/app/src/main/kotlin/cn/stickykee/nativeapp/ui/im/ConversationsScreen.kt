package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Conversation
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
    api: ImApi,
    onOpenChat: (String) -> Unit,
    onBack: () -> Unit,
) {
    // 会话列表状态
    val conversations = remember { mutableStateOf<List<Conversation>>(emptyList()) }
    // 点击事件使用的协程作用域
    val scope = rememberCoroutineScope()

    // 页面初始化拉取会话列表
    LaunchedEffect(Unit) {
        conversations.value = api.conversations()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("消息")
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        if (conversations.value.isEmpty()) {
            // 空状态提示
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text("暂无会话，从联系人发起聊天")
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(conversations.value, key = { it.user }) { c ->
                    Card(
                        onClick = {
                            // 点击会话：先标记已读，再跳转聊天页
                            scope.launch {
                                api.markRead(c.user)
                                onOpenChat(c.user)
                            }
                        }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // 对方用户名
                                Text(
                                    text = c.user,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                // 未读红色角标
                                if (c.unread > 0) {
                                    Badge(
                                        colors = BadgeDefaults.colors(
                                            containerColor = Color.Red,
                                            contentColor = Color.White
                                        )
                                    ) {
                                        Text(text = c.unread.toString())
                                    }
                                }
                            }
                            // 最后一条消息预览与时间
                            Text(
                                text = "${c.last.content.take(30)}  ${c.last.createdAt.take(10)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}