package cn.stickykee.nativeapp.ui.im

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VolumeUp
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.AssistantName
import cn.stickykee.nativeapp.common.api.AssistantUser
import cn.stickykee.nativeapp.common.api.ImApi
import cn.stickykee.nativeapp.common.model.Message
import cn.stickykee.nativeapp.common.model.NativeLayoutShare
import cn.stickykee.nativeapp.common.realtime.WsClient
import cn.stickykee.nativeapp.ui.stock.decodeScaled
import cn.stickykee.nativeapp.service.AssistantPrefs
import cn.stickykee.nativeapp.service.AvatarRepository
import cn.stickykee.nativeapp.ui.components.UserAvatar
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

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
    onShareLayout: (() -> Unit)? = null,
    onLayoutAccepted: (() -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    wsClient: WsClient? = null,
) {
    val c = weChatPalette()
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val avatars by AvatarRepository.avatars.collectAsState()
    val myAvatar = avatars[currentUser].orEmpty()

    // 助手会话（ha-assistant）：自定义形象优先于缓存与首字默认头像
    val isAssistant = otherUser == AssistantUser
    val assistantName by AssistantPrefs.name.collectAsState()
    val assistantAvatar by AssistantPrefs.avatar.collectAsState()
    val otherAvatar = if (isAssistant) assistantAvatar.ifBlank { avatars[otherUser].orEmpty() }
    else avatars[otherUser].orEmpty()

    LaunchedEffect(otherUser) { AvatarRepository.load() }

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
    var shareBusyId by remember(otherUser) { mutableStateOf<Long?>(null) }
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

    // 键盘弹出时收起扩展面板，避免键盘和「+」面板同时占据底部空间
    LaunchedEffect(imeBottom) {
        if (imeBottom > 0) {
            showMore = false
            showEmoji = false
        }
    }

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

    val imagePicker = remember { mutableStateOf<ActivityResultLauncher<String>?>(null) }
    DisposableEffect(context, otherUser) {
        val registry = (context as? ComponentActivity)?.activityResultRegistry
        val launcher = registry?.register(
            "chat-image-picker",
            ActivityResultContracts.GetContent(),
            ActivityResultCallback<Uri?> { uri ->
                if (uri == null) return@ActivityResultCallback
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
            },
        )
        imagePicker.value = launcher
        onDispose { launcher?.unregister() }
    }

    // 接受/拒绝共享布局：成功后立即拉取服务端过滤后的布局覆盖本机
    fun acceptShare(message: Message) {
        if (shareBusyId != null) return
        val isNative = NativeLayoutShare.isNativeTarget(message)
        scope.launch {
            shareBusyId = message.id
            runCatching { api.acceptResult(message.id) }.fold(
                onSuccess = { resp ->
                    if (isNative) {
                        onLayoutAccepted?.invoke()
                        val skipped = NativeLayoutShare.skippedEntities(resp)
                        snackbar?.showSnackbar(
                            if (skipped > 0) "已接受布局；$skipped 个无权限或不存在的实体绑定已自动解绑"
                            else "已接受布局，桌面与卡片已更新",
                        )
                    } else {
                        snackbar?.showSnackbar("已接受共享布局")
                    }
                    refresh(silent = true)
                },
                onFailure = { snackbar?.showSnackbar("接受失败：${it.imErrorMessage()}") },
            )
            shareBusyId = null
        }
    }

    fun declineShare(message: Message) {
        if (shareBusyId != null) return
        scope.launch {
            shareBusyId = message.id
            runCatching { api.decline(message.id) }.fold(
                onSuccess = {
                    snackbar?.showSnackbar("已拒绝该共享布局")
                    refresh(silent = true)
                },
                onFailure = { snackbar?.showSnackbar("拒绝失败：${it.imErrorMessage()}") },
            )
            shareBusyId = null
        }
    }

    // IME 与手势条统一在根布局处理一次（逐边取 max，不会像分别叠加那样双份留白）。
    // 键盘弹出：内容区被限制在键盘上方，输入栏紧贴键盘顶部；键盘收起：输入栏落在手势条上方。
    Column(
        modifier = Modifier
            .fillMaxSize()
            // 根背景透明，让全局主题背景与顶栏自然衔接；仅气泡和扩展面板保留各自配色
            .background(Color.Transparent)
            .windowInsetsPadding(
                WindowInsets.ime
                    .union(WindowInsets.navigationBars)
                    .only(WindowInsetsSides.Bottom)
            ),
    ) {
        // ---------- 顶栏：返回 + 居中头像/昵称 + 更多 ----------
        val chatName = if (isAssistant) assistantName.ifBlank { AssistantName } else otherUser
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(66.dp)
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = p.textHi)
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape)) {
                    UserAvatar(otherUser, otherAvatar, 40.dp)
                }
                Spacer(Modifier.height(2.dp))
                Text(chatName, style = SkType.rowTitle, color = p.textHi, maxLines = 1)
            }
            Box {
                SkIconButton(
                    icon = Icons.Outlined.MoreVert,
                    contentDescription = "更多",
                    onClick = { showMenu = true },
                )
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    containerColor = Sk.surface(),
                ) {
                    DropdownMenuItem(
                        text = { Text("语音通话", style = SkType.body, color = p.textHi) },
                        onClick = { showMenu = false; onStartCall(otherUser) },
                    )
                    if (!isAssistant && onShareLayout != null) {
                        DropdownMenuItem(
                            text = { Text("共享仪表盘布局", style = SkType.body, color = p.textHi) },
                            onClick = {
                                showMenu = false
                                runCatching { onShareLayout() }
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("清空输入", style = SkType.body, color = p.textHi) },
                        onClick = { showMenu = false; input = "" },
                    )
                }
            }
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

            error != null && messages.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                SkEmpty(
                    title = error!!,
                    hint = "历史消息读取失败，可重试",
                    icon = Icons.Rounded.Forum,
                    actionLabel = "重试",
                    onAction = { scope.launch { refresh(silent = false) } },
                )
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
                            TimeDivider(ChatTime.divider(message.createdAt))
                            Spacer(Modifier.height(8.dp))
                        }
                        if (message.status == "recalled") {
                            RecalledHint(
                                if (message.from == currentUser) "你撤回了一条消息" else "对方撤回了一条消息",
                            )
                        } else {
                            MessageRow(
                                message = message,
                                api = api,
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
                                shareBusy = shareBusyId == message.id,
                                onAcceptShare = { acceptShare(message) },
                                onDeclineShare = { declineShare(message) },
                            )
                        }
                    }
                }
            }
        }

        // ---------- 底部输入栏（微信结构：输入框 + 表情 +「+」/发送） ----------
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Transparent),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                showMore = false
                                showEmoji = false
                            }
                        }
                        .padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = input,
                            onValueChange = { input = it },
                            textStyle = SkType.body.copy(color = c.bubbleInInk),
                            cursorBrush = SolidColor(c.green),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { scope.launch { send() } }),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (input.isEmpty()) {
                                        Text("写点什么吧…", style = SkType.body, color = c.hint)
                                    }
                                    inner()
                                }
                            },
                        )
                        PlainChatAction(
                            icon = if (showEmoji) Icons.Rounded.Keyboard else Icons.Outlined.SentimentSatisfied,
                            description = "表情",
                            onClick = {
                                val next = !showEmoji
                                showEmoji = next
                                showMore = false
                                if (next) keyboardController?.hide()
                            },
                        )
                    }
                }

                Spacer(Modifier.width(6.dp))

                if (input.isBlank()) {
                    PlainChatAction(
                        icon = Icons.Rounded.Add,
                        description = "更多功能",
                        onClick = {
                            val next = !showMore
                            showMore = next
                            showEmoji = false
                            if (next) keyboardController?.hide()
                        },
                    )
                } else {
                    WeChatSendButton(
                        enabled = !sending,
                        onClick = { scope.launch { send() } },
                    )
                }
            }

            if (showEmoji) {
                EmojiPanel { input += it }
            }
            if (showMore) {
                MorePanel(
                    onPickImage = {
                        showMore = false
                        imagePicker.value?.launch("image/*")
                    },
                    onTakePhoto = {
                        showMore = false
                        scope.launch { snackbar?.showSnackbar("拍摄暂未开放") }
                    },
                    onCall = {
                        showMore = false
                        onStartCall(otherUser)
                    },
                    onShareLayout = if (!isAssistant && onShareLayout != null) {
                        {
                            showMore = false
                            onShareLayout()
                        }
                    } else null,
                    onTodo = { label ->
                        showMore = false
                        scope.launch { snackbar?.showSnackbar("$label 暂未开放") }
                    },
                )
            }
        }
    }
}

@Composable
private fun MessageRow(
    message: Message,
    api: ImApi,
    mine: Boolean,
    currentUser: String,
    otherUser: String,
    currentAvatar: String,
    otherAvatar: String,
    showTts: Boolean,
    playing: Boolean,
    onTts: () -> Unit,
    shareBusy: Boolean,
    onAcceptShare: () -> Unit,
    onDeclineShare: () -> Unit,
) {
    val p = LocalPalette.current
    val c = weChatPalette()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            Box(Modifier.size(38.dp).clip(CircleShape)) {
                UserAvatar(otherUser, otherAvatar, 38.dp)
            }
            Spacer(Modifier.width(10.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (message.type == "share") {
                ShareLayoutCard(
                    message = message,
                    mine = mine,
                    otherUser = otherUser,
                    busy = shareBusy,
                    onAccept = onAcceptShare,
                    onDecline = onDeclineShare,
                )
            } else when (message.type) {
                "image" -> ChatImageBubble(api, message)
                "audio" -> ChatAudioBubble(message, mine, c)
                else -> Box(
                    modifier = Modifier
                        .widthIn(max = 268.dp)
                        .background(
                            color = if (mine) c.bubbleOut else c.bubbleIn,
                            shape = Sk.shape(22.dp),
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = messageBody(message.type, message.content),
                        color = if (mine) c.bubbleOutInk else c.bubbleInInk,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    )
                }
            }
            // 喇叭只出现在助手会话的对方文字气泡尾部：播放中切成停止图标并高亮
            if (showTts) {
                Spacer(Modifier.width(8.dp))
                SkIconButton(
                    icon = if (playing) Icons.Rounded.Stop else Icons.Outlined.VolumeUp,
                    contentDescription = if (playing) "停止朗读" else "朗读这条回复",
                    onClick = onTts,
                    tint = if (playing) p.onAccent else p.textMid,
                    filled = playing,
                )
            }
        }
        if (mine) {
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(38.dp).clip(CircleShape)) {
                UserAvatar(currentUser, currentAvatar, 38.dp)
            }
        }
    }
}

private fun Message.imageUrl(): String =
    image?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()

private fun Message.audioDuration(): Long =
    audio?.get("duration")?.jsonPrimitive?.longOrNull ?: 0L

@Composable
private fun ChatImageBubble(api: ImApi, message: Message) {
    val p = LocalPalette.current
    val url = remember(message.id) { message.imageUrl() }
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url.isNotBlank()) {
            bitmap = runCatching { decodeScaled(api.mediaBytes(url), 240) }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(132.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Sk.surfaceHigh()),
        contentAlignment = Alignment.Center,
    ) {
        val bm = bitmap
        if (bm != null) {
            Image(
                bitmap = bm,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(message.image?.get("name")?.jsonPrimitive?.contentOrNull ?: "[图片]", style = SkType.sub, color = p.textLow)
        }
    }
}

@Composable
private fun ChatAudioBubble(message: Message, mine: Boolean, c: WeChatPalette) {
    val p = LocalPalette.current
    val duration = message.audioDuration()
    Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        Box(
            modifier = Modifier
                .width(150.dp)
                .clip(Sk.shape(18.dp))
                .background(if (mine) c.bubbleOut else c.bubbleIn)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (mine) c.bubbleOutInk.copy(alpha = 0.18f) else c.bubbleOut.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.PlayArrow,
                        contentDescription = "播放语音",
                        tint = if (mine) c.bubbleOutInk else c.bubbleOut,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    repeat(18) { index ->
                        val barHeight = 6.dp + ((index * 7) % 12).dp
                        Box(
                            Modifier
                                .width(2.dp)
                                .height(barHeight)
                                .background(
                                    if (mine) c.bubbleOutInk.copy(alpha = 0.72f)
                                    else c.bubbleOut.copy(alpha = 0.55f),
                                    CircleShape,
                                ),
                        )
                        Spacer(Modifier.width(3.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "%02d''".format(duration),
            style = SkType.label,
            color = p.textLow,
            modifier = Modifier.padding(end = 4.dp),
        )
    }
}

/** 仪表盘布局共享气泡：显示目标端与处理状态；接收方待处理时可直接接受/拒绝。 */
@Composable
private fun ShareLayoutCard(
    message: Message,
    mine: Boolean,
    otherUser: String,
    busy: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val p = LocalPalette.current
    val pending = message.status.isBlank() || message.status == "pending"
    val native = NativeLayoutShare.isNativeTarget(message)
    SkSurface(
        modifier = Modifier.widthIn(max = 276.dp),
        radius = 20.dp,
        contentPadding = PaddingValues(14.dp),
        elevation = 4.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(p.accent.copy(alpha = 0.14f), Sk.shape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Share, null, tint = p.accentInk, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (native) "原生仪表盘布局" else "仪表盘共享",
                    style = SkType.rowTitle,
                    color = p.textHi,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = NativeLayoutShare.targetsLabel(message),
                    style = SkType.sub,
                    color = p.textLow,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        val desc = when {
            mine -> "已发送给 $otherUser · ${NativeLayoutShare.statusLabel(message.status)}"
            pending -> "接受后会覆盖你的桌面与卡片布局；无权限或不存在的实体绑定会自动解绑。"
            message.status == "accepted" -> "已接受，桌面与卡片布局已更新（无权实体已解绑）。"
            message.status == "declined" -> "已拒绝该共享布局。"
            else -> NativeLayoutShare.statusLabel(message.status)
        }
        Text(text = desc, style = SkType.sub, color = p.textMid, lineHeight = 18.sp)
        if (!mine && pending) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .background(p.accent, Sk.shape(13.dp))
                        .clip(Sk.shape(13.dp))
                        .clickable(enabled = !busy, onClick = onAccept),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (busy) "处理中…" else "接受", style = SkType.rowTitle, color = p.onAccent)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .background(p.accent.copy(alpha = 0.10f), Sk.shape(13.dp))
                        .clip(Sk.shape(13.dp))
                        .clickable(enabled = !busy, onClick = onDecline),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("拒绝", style = SkType.rowTitle, color = p.accentInk)
                }
            }
        }
    }
}

/** 时间分隔：一枚半透明小胶囊，替代裸文字 */
@Composable
private fun TimeDivider(text: String) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = p.textLow,
            style = SkType.label,
            modifier = Modifier
                .background(Sk.surfaceHigh(), CircleShape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun RecalledHint(text: String) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(text, color = p.textLow, style = SkType.sub)
    }
}

@Composable
private fun PlainChatAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val c = weChatPalette()
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = c.icon, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun WeChatSendButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = weChatPalette()
    Box(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) c.green else c.green.copy(alpha = 0.45f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("发送", color = Color.White, style = SkType.body)
    }
}

@Composable
private fun EmojiPanel(onPick: (String) -> Unit) {
    val c = weChatPalette()
    val pages = remember {
        listOf(
            "😀", "😁", "😂", "🤣", "😃", "😄", "😅", "😆",
            "😉", "😊", "😋", "😎", "😍", "😘", "🥰", "😗",
            "🤗", "🤔", "😐", "😶", "🙄", "😏", "😴", "😌",
            "😛", "😜", "😝", "🤤", "😒", "😔", "😢", "😭",
            "😤", "😠", "😡", "🤯", "😱", "🥵", "🥶", "😨",
            "👍", "👎", "👏", "🙌", "🤝", "🙏", "💪", "✌️",
            "🎉", "🎁", "🌹", "🔥", "⭐", "❤️", "💔", "💯",
        ).chunked(8)
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bar)
            .padding(top = 14.dp, bottom = 10.dp),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                pages[page].forEach { emoji ->
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onPick(emoji) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(emoji, fontSize = 22.sp)
                    }
                }
            }
        }

        if (pages.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pages.size) { index ->
                    val selected = index == pagerState.currentPage
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (selected) 6.dp else 5.dp)
                            .clip(CircleShape)
                            .background(if (selected) c.icon else c.divider),
                    )
                }
            }
        }
    }
}

@Composable
private fun MorePanel(
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
    onCall: () -> Unit,
    onShareLayout: (() -> Unit)?,
    onTodo: (String) -> Unit,
) {
    val c = weChatPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bar)
            .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MoreItem(Icons.Outlined.PhotoLibrary, "相册", onPickImage, Modifier.weight(1f))
        MoreItem(Icons.Outlined.PhotoCamera, "拍摄", onTakePhoto, Modifier.weight(1f))
        MoreItem(Icons.Outlined.Call, "语音通话", onCall, Modifier.weight(1f))
        if (onShareLayout != null) {
            MoreItem(Icons.Outlined.Share, "共享布局", onShareLayout, Modifier.weight(1f))
        } else {
            MoreItem(Icons.Outlined.Description, "文件", { onTodo("文件") }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MoreItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = weChatPalette()
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.bubbleIn)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = c.icon, modifier = Modifier.size(27.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = c.summary, style = SkType.sub, maxLines = 1)
    }
}
