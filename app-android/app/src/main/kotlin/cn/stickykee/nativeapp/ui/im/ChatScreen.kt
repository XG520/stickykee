package cn.stickykee.nativeapp.ui.im

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.AssistantName
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Message
import cn.stickykee.nativeapp.common.realtime.WsClient
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.UserAvatar
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import kotlinx.coroutines.launch

/**
 * 微信聊天页。
 *
 * 布局：顶栏（返回 + 昵称居中 + 「…」）→ 消息区（左右分列、头像、时间分隔、
 * 对方白气泡 / 自己绿气泡、撤回提示居中）→ 底部输入栏（语音 + 输入框 + 表情 +「+」/发送）。
 *
 * 与历史实现的关键差异：历史消息拉取、发送、图片发送全部 runCatching 兜底；
 * 任何加密 / 网络异常都只提示或显示重试态，不会冒泡到 Compose 主线程协程导致闪退。
 */
@Composable
fun ChatScreen(
    api: ImApi,
    currentUser: String,
    otherUser: String,
    onBack: () -> Unit,
    onStartCall: (String) -> Unit = {},
    snackbar: SnackbarHostState? = null,
    wsClient: WsClient? = null,
) {
    val c = weChatPalette()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val avatars by AvatarRepository.avatars.collectAsState()
    val myAvatar = avatars[currentUser].orEmpty()

    // 助手会话（ha-assistant）：自定义形象优先于缓存与首字默认头像
    val isAssistant = otherUser == AssistantUser
    val assistantName by AssistantPrefs.name.collectAsState()
    val assistantAvatar by AssistantPrefs.avatar.collectAsState()
    val otherAvatar = if (isAssistant) assistantAvatar.ifBlank { avatars[otherUser].orEmpty() }
    else avatars[otherUser].orEmpty()

    // TTS：引擎 + 音色 + 语速；edge 需拼成 edge:<voice> 传服务端，system 只走本机引擎
    val ttsEngine by AssistantPrefs.ttsEngine.collectAsState()
    val edgeVoice by AssistantPrefs.edgeVoice.collectAsState()
    val ttsRate by AssistantPrefs.ttsRate.collectAsState()
    val autoTts by AssistantPrefs.chatTtsAuto.collectAsState()

    val tts = remember(context) { ChatTtsController(scope, context) }
    val playback by tts.state.collectAsState()
    DisposableEffect(tts) { onDispose { tts.release() } }

    // 进入会话时回读助手偏好（自定义形象 / 引擎 / 音色 / 语速 / 自动朗读）
    LaunchedEffect(Unit) { runCatching { AssistantPrefs.load() } }

    // 朗读失败不静默：给一条 snackbar 提示
    LaunchedEffect(playback.error) {
        val err = playback.error
        if (err != null) snackbar?.showSnackbar(err)
    }

    val engineArg = {
        if (ttsEngine == "edge" && edgeVoice.isNotBlank()) "edge:$edgeVoice" else ttsEngine
    }
    val speak: (Long, String) -> Unit = { id, text ->
        tts.toggle(api, id, text, engineArg(), ttsRate.toFloatOrNull() ?: 1f)
    }

    var messages by remember(otherUser) { mutableStateOf<List<Message>>(emptyList()) }
    var loading by remember(otherUser) { mutableStateOf(true) }
    var error by remember(otherUser) { mutableStateOf<String?>(null) }
    var input by remember(otherUser) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val listState = remember(otherUser) { LazyListState() }

    var lastSeenId by remember(otherUser) { mutableStateOf(0L) }
    var autoBaseline by remember(otherUser) { mutableStateOf(false) }

    suspend fun refresh(silent: Boolean) {
        if (!silent) {
            loading = true
            error = null
        }
        val result = runCatching { api.history(otherUser) }
        result.fold(
            onSuccess = { list ->
                val arrived = if (autoBaseline) list.filter { it.id > lastSeenId } else emptyList()
                messages = list
                lastSeenId = list.maxOfOrNull { it.id } ?: lastSeenId
                autoBaseline = true
                error = null
                loading = false
                // 自动朗读只针对「新到达」的助手文字回复：首次拉历史、自己的消息、撤回消息都不读
                if (autoTts && isAssistant && !tts.state.value.playing) {
                    arrived.lastOrNull()
                        ?.takeIf { it.type == "text" && it.from == AssistantUser && it.status != "recalled" }
                        ?.let { speak(it.id, it.content) }
                }
            },
            onFailure = { error = it.imErrorMessage(); loading = false },
        )
    }

    LaunchedEffect(otherUser) { refresh(silent = false) }

    // WS 推送：其它设备写入的消息也要在页面停留期间刷新，「自动朗读」对新到达的助手回复才生效。
    // events 只分发帧的 type（拿不到 reason/peer），所以按 type=="im" 在当前会话做一次静默刷新。
    LaunchedEffect(wsClient) {
        val ws = wsClient ?: return@LaunchedEffect
        ws.events.collect { type ->
            if (type == "im" && !loading) refresh(silent = true)
        }
    }

    // 键盘底部 insets：键盘弹出会让消息区视口变小，需重新滚到底，避免最后一条气泡被裁成半截
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)

    // 新消息到达 / 键盘弹出收起后滚到底部；解析失败的旧数据不参与滚动计算
    LaunchedEffect(messages.size, imeBottom) {
        if (messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(messages.size - 1) }
        }
    }

    suspend fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending) return
        sending = true
        val result = runCatching { api.sendText(otherUser, text) }
        result.fold(
            onSuccess = {
                input = ""
                showMore = false
                showEmoji = false
                refresh(silent = true)
            },
            onFailure = {
                snackbar?.showSnackbar("发送失败：${it.imErrorMessage()}")
            },
        )
        sending = false
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null) {
                snackbar?.showSnackbar("读取图片失败")
                return@launch
            }
            val result = runCatching { api.sendImage(otherUser, bytes, "image.jpg") }
            result.fold(
                onSuccess = { showMore = false; refresh(silent = true) },
                onFailure = { snackbar?.showSnackbar("发送图片失败：${it.imErrorMessage()}") },
            )
        }
    }

    // IME 与手势条统一在根布局处理一次（逐边取 max，不会像分别叠加那样双份留白）。
    // 键盘弹出：内容区被限制在键盘上方，输入栏紧贴键盘顶部；键盘收起：输入栏落在手势条上方。
    Column(
        modifier = Modifier
            .fillMaxSize()
            // 根背景透明，让全局主题背景与顶栏自然衔接；气泡和输入栏保留各自配色
            .background(Color.Transparent)
            .windowInsetsPadding(
                WindowInsets.ime
                    .union(WindowInsets.navigationBars)
                    .only(WindowInsetsSides.Bottom)
            ),
    ) {
        // ---------- 顶栏 ----------
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(48.dp)
                .background(DesignTokens.topBarBackground),
        ) {
            Row(modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = c.icon)
                }
            }
            Text(
                // 助手会话：自定义名称优先，未设置时回落到默认「智家助手」
                text = if (isAssistant) assistantName.ifBlank { AssistantName } else otherUser,
                fontSize = 17.sp,
                fontWeight = FontWeight.W600,
                color = c.title,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp),
            )
            Row(modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, "更多", tint = c.icon)
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("语音通话", color = c.title) },
                        onClick = { showMenu = false; onStartCall(otherUser) },
                    )
                    DropdownMenuItem(
                        text = { Text("清空输入", color = c.title) },
                        onClick = { showMenu = false; input = "" },
                    )
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(c.divider),
            )
        }

        // ---------- 消息区 ----------
        when {
            loading && messages.isEmpty() -> Box(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    color = c.green,
                    modifier = Modifier.size(28.dp),
                )
            }

            error != null && messages.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(error!!, color = c.summary, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.green)
                        .clickable { scope.launch { refresh(silent = false) } }
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) {
                    Text("重试", color = Color.White, fontSize = 14.sp)
                }
            }

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(messages, key = { _, m -> m.id }) { index, message ->
                    Column {
                        if (ChatTime.needsDivider(messages.getOrNull(index - 1)?.createdAt, message.createdAt)) {
                            TimeDivider(ChatTime.divider(message.createdAt), c)
                            Spacer(Modifier.height(8.dp))
                        }
                        if (message.status == "recalled") {
                            RecalledHint(
                                if (message.from == currentUser) "你撤回了一条消息" else "对方撤回了一条消息",
                                c,
                            )
                        } else {
                            MessageRow(
                                message = message,
                                mine = message.from == currentUser,
                                currentUser = currentUser,
                                otherUser = otherUser,
                                currentAvatar = myAvatar,
                                otherAvatar = otherAvatar,
                                showTts = isAssistant &&
                                    message.type == "text" &&
                                    message.from == AssistantUser &&
                                    message.status != "recalled",
                                playing = playback.playing && playback.messageId == message.id,
                                onTts = { speak(message.id, message.content) },
                                c = c,
                            )
                        }
                    }
                }
            }
        }

        // ---------- 底部输入栏 ----------
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bar),
        ) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.divider))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IconButton(onClick = {
                    scope.launch { snackbar?.showSnackbar("语音消息暂未开放") }
                }) {
                    Icon(Icons.Outlined.Mic, "语音", tint = c.icon)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.inputBg)
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = TextStyle(fontSize = 16.sp, color = c.title),
                        cursorBrush = SolidColor(c.green),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { scope.launch { send() } }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = { showEmoji = !showEmoji; showMore = false }) {
                    Icon(Icons.Outlined.SentimentSatisfied, "表情", tint = c.icon)
                }
                if (input.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (sending) c.green.copy(alpha = 0.6f) else c.green)
                            .clickable(enabled = !sending) { scope.launch { send() } }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("发送", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.W500)
                    }
                } else {
                    IconButton(onClick = { showMore = !showMore; showEmoji = false }) {
                        Icon(Icons.Outlined.Add, "更多", tint = c.icon)
                    }
                }
            }

            if (showEmoji) EmojiPanel(c) { input += it }
            if (showMore) MorePanel(
                c = c,
                onPickImage = { imagePicker.launch("image/*") },
                onCall = { showMore = false; onStartCall(otherUser) },
                onTodo = { label -> scope.launch { snackbar?.showSnackbar("$label 暂未开放") } },
            )
        }
    }
}

@Composable
private fun MessageRow(
    message: Message,
    mine: Boolean,
    currentUser: String,
    otherUser: String,
    currentAvatar: String,
    otherAvatar: String,
    showTts: Boolean,
    playing: Boolean,
    onTts: () -> Unit,
    c: WeChatPalette,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!mine) {
            UserAvatar(otherUser, otherAvatar, 40.dp)
            Spacer(Modifier.width(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .background(
                        color = if (mine) c.bubbleOut else c.bubbleIn,
                        shape = ChatBubbleShape(mine),
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text(
                    text = messageBody(message.type, message.content),
                    color = if (mine) c.bubbleOutInk else c.bubbleInInk,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                )
            }
            // 喇叭只出现在助手会话的对方文字气泡尾部：播放中切成停止图标并高亮
            if (showTts) {
                Spacer(Modifier.width(6.dp))
                IconButtonSlot(
                    icon = if (playing) Icons.Filled.Stop else Icons.Outlined.VolumeUp,
                    contentDescription = if (playing) "停止朗读" else "朗读这条回复",
                    onClick = onTts,
                    tint = if (playing) c.green else c.icon,
                    filled = playing,
                )
            }
        }
        if (mine) {
            Spacer(Modifier.width(8.dp))
            UserAvatar(currentUser, currentAvatar, 40.dp)
        }
    }
}

@Composable
private fun TimeDivider(text: String, c: WeChatPalette) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text, color = c.time, fontSize = 11.sp)
    }
}

@Composable
private fun RecalledHint(text: String, c: WeChatPalette) {
    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(text, color = c.time, fontSize = 12.sp)
    }
}

@Composable
private fun EmojiPanel(c: WeChatPalette, onPick: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(c.bar).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        listOf("\uD83D\uDE00", "\uD83D\uDE02", "\uD83E\uDD70", "\uD83D\uDC4D",
            "\uD83C\uDF89", "❤️", "\uD83D\uDE2D", "\uD83D\uDE4F").forEach { emoji ->
            IconButton(onClick = { onPick(emoji) }) {
                Text(emoji, fontSize = 23.sp)
            }
        }
    }
}

@Composable
private fun MorePanel(
    c: WeChatPalette,
    onPickImage: () -> Unit,
    onCall: () -> Unit,
    onTodo: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.chatBg)
            .padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        MoreItem(Icons.Outlined.PhotoLibrary, "相册", c, onPickImage)
        MoreItem(Icons.Outlined.PhotoCamera, "拍摄", c) { onTodo("拍摄") }
        MoreItem(Icons.Outlined.Call, "语音通话", c, onCall)
        MoreItem(Icons.Outlined.Description, "文件", c) { onTodo("文件") }
    }
}

@Composable
private fun MoreItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    c: WeChatPalette,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.inputBg)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = c.icon, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = c.summary, fontSize = 11.sp)
    }
}
