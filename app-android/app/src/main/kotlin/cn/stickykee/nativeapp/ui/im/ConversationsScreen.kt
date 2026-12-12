package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.AssistantName
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Conversation
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.UserAvatar
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import kotlinx.coroutines.launch

private data class ConvState(
    val loading: Boolean = false,
    val items: List<Conversation> = emptyList(),
    val error: String? = null,
)

/**
 * 微信「消息」会话列表。
 *
 * 布局：顶栏（返回 + 标题 + 发起聊天）→ 搜索框 → 会话行（头像 / 名称 / 摘要 / 时间 / 未读红点 / inset 分割线）。
 * 所有网络读取均走 runCatching 兜底：加载失败只显示可重试的错误态，绝不把异常抛到
 * Compose 主线程协程造成闪退（历史问题：AES-GCM 解密失败直接冒泡导致进程崩溃）。
 */
@Composable
fun ConversationsScreen(
    api: ImApi,
    onOpenChat: (String) -> Unit,
    onBack: () -> Unit,
) {
    val c = weChatPalette()
    val scope = rememberCoroutineScope()
    val avatars by AvatarRepository.avatars.collectAsState()
    // 助手会话形象：设置里自定义的名称 / 头像优先，清空后回落默认与缓存
    val assistantName by AssistantPrefs.name.collectAsState()
    val assistantAvatar by AssistantPrefs.avatar.collectAsState()
    fun displayName(user: String) =
        if (user == AssistantUser) assistantName.ifBlank { AssistantName } else user
    fun displayAvatar(user: String) =
        if (user == AssistantUser && assistantAvatar.isNotBlank()) assistantAvatar else avatars[user].orEmpty()

    var state by remember { mutableStateOf(ConvState(loading = true)) }
    var query by remember { mutableStateOf("") }
    var showContacts by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf<List<String>>(emptyList()) }
    var contactsLoading by remember { mutableStateOf(false) }
    var contactsError by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        state = ConvState(loading = true)
        val result = runCatching { api.conversations() }
        state = result.fold(
            onSuccess = { ConvState(items = it) },
            onFailure = { ConvState(error = it.imErrorMessage()) },
        )
    }

    suspend fun loadContacts() {
        contactsLoading = true
        contactsError = null
        val result = runCatching { api.contacts() }
        result.fold(
            onSuccess = { contacts = it; contactsLoading = false },
            onFailure = { contactsError = it.imErrorMessage(); contactsLoading = false },
        )
    }

    LaunchedEffect(Unit) { reload() }

    val visible = remember(query, state.items) {
        if (query.isBlank()) state.items
        else state.items.filter {
            it.user.contains(query, ignoreCase = true) ||
                conversationPreview(it.last.type, it.last.content, it.last.status)
                    .contains(query, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 根背景透明，让全局主题背景与顶栏自然衔接；搜索框等功能控件保留各自配色
            .background(Color.Transparent)
            .navigationBarsPadding(),
    ) {
        // ---------- 顶栏 ----------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(48.dp)
                .background(DesignTokens.topBarBackground)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = c.icon)
            }
            Text(
                text = "消息",
                fontSize = 18.sp,
                fontWeight = FontWeight.W600,
                color = c.title,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            IconButton(onClick = {
                showContacts = true
                scope.launch { loadContacts() }
            }) {
                Icon(Icons.Outlined.Add, "发起聊天", tint = c.icon)
            }
        }

        // ---------- 搜索框（微信常驻） ----------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bar)
                .padding(horizontal = 12.dp, vertical = 7.dp)
                .height(36.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(c.inputBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = c.hint, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = c.title),
                cursorBrush = SolidColor(c.green),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (query.isEmpty()) Text("搜索", color = c.hint, fontSize = 14.sp)
                    inner()
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.Close, "清空", tint = c.hint, modifier = Modifier.size(16.dp))
                }
            }
        }

        // ---------- 内容 ----------
        when {
            state.loading -> CenterHint(c, "正在加载会话…", loading = true)

            state.error != null -> CenterHint(
                c,
                state.error!!,
                actionLabel = "重试",
                onAction = { scope.launch { reload() } },
            )

            visible.isEmpty() -> CenterHint(
                c,
                if (query.isBlank()) "暂无会话" else "没有找到相关会话",
                hint = if (query.isBlank()) "点击右上角 + 从联系人发起聊天" else "换个关键词试试",
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                items(visible, key = { it.user }) { conv ->
                    ConversationRow(
                        conv = conv,
                        name = displayName(conv.user),
                        avatar = displayAvatar(conv.user),
                        c = c,
                        onClick = {
                            scope.launch {
                                // 标记已读失败不阻断进入聊天；跳转本身不依赖网络结果
                                runCatching { api.markRead(conv.user) }
                                onOpenChat(conv.user)
                            }
                        },
                    )
                }
            }
        }
    }

    // ---------- 发起聊天 ----------
    if (showContacts) {
        AlertDialog(
            onDismissRequest = { showContacts = false },
            containerColor = c.listBg,
            title = { Text("发起聊天", color = c.title, fontSize = 17.sp, fontWeight = FontWeight.W600) },
            text = {
                when {
                    contactsLoading -> Box(
                        Modifier.fillMaxWidth().height(96.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(color = c.green) }

                    contactsError != null -> Column {
                        Text(contactsError!!, color = c.summary, fontSize = 14.sp)
                        TextButton(onClick = { scope.launch { loadContacts() } }) {
                            Text("重试", color = c.green)
                        }
                    }

                    contacts.isEmpty() -> Text("暂无可聊天的联系人", color = c.summary, fontSize = 14.sp)

                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(contacts, key = { it }) { name ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showContacts = false
                                        onOpenChat(name)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                UserAvatar(name, displayAvatar(name), 38.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(displayName(name), color = c.title, fontSize = 15.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showContacts = false }) { Text("取消", color = c.summary) }
            },
        )
    }
}

@Composable
private fun ConversationRow(
    conv: Conversation,
    name: String,
    avatar: String,
    c: WeChatPalette,
    onClick: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(conv.user, avatar, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.W500,
                    color = c.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = conversationPreview(conv.last.type, conv.last.content, conv.last.status),
                    fontSize = 13.sp,
                    color = c.summary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(ChatTime.conversation(conv.last.createdAt), fontSize = 11.sp, color = c.time)
                if (conv.unread > 0) {
                    UnreadBadge(conv.unread, c.unread)
                } else if (conv.pending > 0) {
                    Text("待处理 ${conv.pending}", fontSize = 10.sp, color = c.summary)
                }
            }
        }
        // 微信分割线：从头像右侧起（16 + 48 + 12 = 76dp）
        Box(
            Modifier
                .padding(start = 76.dp)
                .fillMaxWidth()
                .height(0.5.dp)
                .background(c.divider),
        )
    }
}

@Composable
private fun UnreadBadge(count: Int, color: Color) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 18.dp)
            .height(18.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(color)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun CenterHint(
    c: WeChatPalette,
    text: String,
    hint: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    loading: Boolean = false,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(color = c.green, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(16.dp))
        }
        Text(text, color = c.summary, fontSize = 14.sp)
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            Text(hint, color = c.time, fontSize = 12.sp)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            TextButton(
                onClick = onAction,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(c.green)
                    .padding(horizontal = 12.dp),
            ) {
                Text(actionLabel, color = Color.White, fontSize = 14.sp)
            }
        }
    }
}
