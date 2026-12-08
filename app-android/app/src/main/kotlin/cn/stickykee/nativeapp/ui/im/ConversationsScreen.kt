package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Conversation
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.EmptyState
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

@Composable
fun ConversationsScreen(
    api: ImApi,
    onOpenChat: (String) -> Unit,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens

    // 会话列表状态
    val conversations = remember { mutableStateOf<List<Conversation>>(emptyList()) }
    // 点击事件使用的协程作用域
    val scope = rememberCoroutineScope()

    // 页面初始化拉取会话列表
    LaunchedEffect(Unit) {
        conversations.value = api.conversations()
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "消息",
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
        if (conversations.value.isEmpty()) {
            EmptyState(
                title = "暂无会话",
                hint = "从联系人发起聊天",
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(t.space2),
                verticalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                items(conversations.value, key = { it.user }) { c ->
                    ListItemRow(
                        title = c.user,
                        sub = "${c.last.content.take(30)}  ${c.last.createdAt.take(10)}",
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Outlined.Person,
                                contentDescription = c.user,
                                tint = p.textMid,
                                modifier = Modifier.size(t.iconSize),
                            )
                        },
                        trailingContent = {
                            if (c.unread > 0) {
                                Chip(
                                    text = "未读 ${c.unread}",
                                    selected = false,
                                    tone = ChipTone.Err,
                                    onClick = {},
                                )
                            }
                        },
                        onClick = {
                            // 点击会话：先标记已读，再跳转聊天页
                            scope.launch {
                                api.markRead(c.user)
                                onOpenChat(c.user)
                            }
                        },
                    )
                }
            }
        }
    }
}
