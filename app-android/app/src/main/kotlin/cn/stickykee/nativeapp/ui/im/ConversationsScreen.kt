package cn.stickykee.nativeapp.ui.im

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.AssistantName
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Conversation
import cn.stickykee.nativeapp.common.realtime.EntityStateStore
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.UserAvatar
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkHero
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkPage
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSheet
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.notification.NOTIFICATION_DOMAIN
import cn.stickykee.nativeapp.ui.notification.notifBody
import cn.stickykee.nativeapp.ui.notification.notifTitle
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

private data class ConvState(
    val loading: Boolean = false,
    val items: List<Conversation> = emptyList(),
    val error: String? = null,
)

/**
 * 消息会话列表（v2「柔光层」）。
 *
 * 旧实现用一套独立的微信绿配色（weChatPalette），换主题时不跟随；这一版全部改读 LocalPalette，
 * 主题换色/明暗/图标包即时生效。业务逻辑（拉会话、标记已读、联系人发起聊天、失败兜底）保持不变。
 */
@Composable
fun ConversationsScreen(
    api: ImApi,
    store: EntityStateStore,
    onOpenNotifications: () -> Unit,
    onOpenChat: (String) -> Unit,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val avatars by AvatarRepository.avatars.collectAsState()
    val assistantName by AssistantPrefs.name.collectAsState()
    val assistantAvatar by AssistantPrefs.avatar.collectAsState()

    // HA 持久通知：与会话同级置顶展示（对齐 web 套壳「系统通知」伪会话），
    // 数据来自实体缓存中的 persistent_notification 域，点击进入独立通知页。
    val states by store.states.collectAsState()
    val notices = states.values
        .filter { it.domain == NOTIFICATION_DOMAIN }
        .sortedByDescending { it.lastUpdated }
    val latestNotice = notices.firstOrNull()
    val noticePreview = latestNotice?.let { notifBody(it).ifBlank { notifTitle(it) } } ?: "暂无通知"
    val noticeTime = latestNotice?.let { ChatTime.divider(it.lastUpdated) }.orEmpty()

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
        AvatarRepository.load()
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
    var searchOpen by remember { mutableStateOf(false) }

    val totalUnread = remember(state.items) { state.items.sumOf { it.unread } }
    val subtitle = when {
        state.loading && state.items.isEmpty() -> "正在同步会话…"
        state.items.isEmpty() -> "还没有会话"
        totalUnread > 0 -> "${state.items.size} 个会话 · $totalUnread 条未读"
        else -> "${state.items.size} 个会话 · 全部已读"
    }

    // 与「设备·场景 / 数据分析」同一套页头：大标题 + 概要副标题 + 右上角圆形动作，
    // 系统通知和会话各自成区、各自有计数，不再是页面上一条悬空的行。
    SkPage {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SkHero(
                title = "消息",
                subtitle = subtitle,
                onBack = onBack,
                actions = {
                    SkIconButton(
                        icon = Icons.Outlined.Search,
                        contentDescription = if (searchOpen) "收起搜索" else "搜索会话",
                        onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) query = ""
                        },
                        filled = searchOpen,
                    )
                    SkIconButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = "发起聊天",
                        onClick = {
                            showContacts = true
                            scope.launch { loadContacts() }
                        },
                    )
                },
            )

            if (searchOpen) {
                SkSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索会话或消息内容",
                    modifier = Modifier.padding(horizontal = Sk.pageH).padding(top = 12.dp),
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = Sk.pageH, end = Sk.pageH, top = 14.dp, bottom = Sk.listBottom),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "notice_label") {
                    SkSectionLabel(
                        text = "系统通知",
                        count = if (notices.size > 0) "${notices.size} 条" else null,
                    )
                }
                item(key = "notice_row") {
                    SkSurface(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        tint = p.accent,
                        tintAlpha = 0.05f,
                    ) {
                        NotifyEntryRow(
                            count = notices.size,
                            preview = noticePreview,
                            time = noticeTime,
                            onClick = onOpenNotifications,
                        )
                    }
                }

                item(key = "conv_label") {
                    SkSectionLabel(
                        text = if (query.isBlank()) "会话" else "搜索结果",
                        count = if (state.error != null) null else "${visible.size} 个",
                    )
                }

                when {
                    state.loading && state.items.isEmpty() -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = p.accentInk, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                        }
                    }

                    state.error != null -> item(key = "error") {
                        SkEmpty(
                            title = state.error!!,
                            hint = "消息解密或网络异常都不会影响其他页面，可重试",
                            icon = Icons.Rounded.Forum,
                            actionLabel = "重试",
                            onAction = { scope.launch { reload() } },
                            modifier = Modifier.fillMaxWidth().height(300.dp),
                        )
                    }

                    visible.isEmpty() -> item(key = "empty") {
                        SkEmpty(
                            title = if (query.isBlank()) "暂无会话" else "没有匹配的会话",
                            hint = if (query.isBlank()) "点右上角 ＋ 从联系人发起聊天" else "换个关键词试试",
                            icon = Icons.Rounded.Forum,
                            modifier = Modifier.fillMaxWidth().height(300.dp),
                        )
                    }

                    else -> items(visible, key = { it.user }) { conv ->
                        SkSurface(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            ConversationRow(
                                conv = conv,
                                name = displayName(conv.user),
                                avatar = displayAvatar(conv.user),
                                onClick = {
                                    scope.launch {
                                        runCatching { api.markRead(conv.user) }
                                        onOpenChat(conv.user)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showContacts) {
        // 与其余页面统一走底部弹层 SkSheet，不再用 Material 默认对话框
        SkSheet(
            title = "发起聊天",
            subtitle = when {
                contactsLoading -> "正在加载联系人…"
                contactsError != null -> "联系人加载失败"
                else -> "选择一位联系人开始对话"
            },
            onDismiss = { showContacts = false },
            scrollable = false,
        ) {
            when {
                contactsLoading -> Box(
                    Modifier.fillMaxWidth().height(120.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = p.accentInk, strokeWidth = 2.dp, modifier = Modifier.size(26.dp)) }

                contactsError != null -> {
                    Text(contactsError!!, style = SkType.sub, color = p.textMid)
                    Spacer(Modifier.height(10.dp))
                    SkButton(
                        text = "重试",
                        onClick = { scope.launch { loadContacts() } },
                        style = SkButtonStyle.Secondary,
                    )
                }

                contacts.isEmpty() -> Box(
                    Modifier.fillMaxWidth().height(96.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("暂无可聊天的联系人", style = SkType.sub, color = p.textMid) }

                else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(contacts, key = { it }) { name ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(Sk.shape(Sk.radiusInner))
                                .clickable {
                                    showContacts = false
                                    onOpenChat(name)
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(38.dp).clip(CircleShape)) {
                                UserAvatar(name, displayAvatar(name), 38.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(displayName(name), style = SkType.rowTitle, color = p.textHi)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(
    conv: Conversation,
    name: String,
    avatar: String,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(Sk.shape(Sk.radiusInner))
            .skPressable(scaleTo = 0.985f, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape)) {
            UserAvatar(conv.user, avatar, 52.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    style = SkType.rowTitle,
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = ChatTime.conversation(conv.last.createdAt),
                    style = SkType.sub,
                    color = p.textLow,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = conversationPreview(conv.last.type, conv.last.content, conv.last.status),
                style = SkType.sub,
                color = if (conv.unread > 0) p.textHi else p.textMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (conv.unread > 0) {
                Box(
                    modifier = Modifier
                        .height(20.dp)
                        .background(p.err, CircleShape)
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (conv.unread > 99) "99+" else conv.unread.toString(),
                        style = SkType.label.copy(fontSize = 11.sp),
                        color = Color.White,
                    )
                }
            }
            if (conv.pending > 0) {
                Text("待处理 ${conv.pending}", style = SkType.sub, color = p.textLow)
            }
        }
    }
}

/** 「系统通知」入口行：与会话同级置顶，点击进入 HA 持久通知列表。 */
@Composable
private fun NotifyEntryRow(
    count: Int,
    preview: String,
    time: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(Sk.shape(Sk.radiusInner))
            .skPressable(scaleTo = 0.985f, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkIconBadge(
            icon = Icons.Outlined.Notifications,
            tone = p.accent,
            size = Sk.badge,
            glyphSize = Sk.glyph,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "系统通知",
                    style = SkType.rowTitle,
                    color = p.textHi,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                if (time.isNotBlank()) {
                    Text(time, style = SkType.sub, color = p.textLow)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = preview,
                style = SkType.sub,
                color = p.textMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        if (count > 0) {
            Box(
                modifier = Modifier
                    .height(20.dp)
                    .background(p.err, CircleShape)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (count > 99) "99+" else count.toString(),
                    style = SkType.label.copy(fontSize = 11.sp),
                    color = Color.White,
                )
            }
        }
    }
}
