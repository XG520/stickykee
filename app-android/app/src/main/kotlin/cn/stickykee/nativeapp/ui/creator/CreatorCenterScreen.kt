package cn.stickykee.nativeapp.ui.creator

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.ApiException
import cn.stickykee.nativeapp.common.api.CreatorStatusDto
import cn.stickykee.nativeapp.common.api.MarketApi
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkButtonStyle
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSurface
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skGlow
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 手机端创作中心（独立功能）：发布京东创作者中心文章 / 动态 / 视频，
 * 并复用「设置 → AI」中配置的模型润色或生成文章、动态文案。
 */
@Composable
fun CreatorCenterScreen(
    marketApi: MarketApi,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }

    var status by remember { mutableStateOf<CreatorStatusDto?>(null) }
    var statusLoading by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf(0) }

    // 文章
    var articleTitle by remember { mutableStateOf("") }
    var articleBody by remember { mutableStateOf("") }
    var articlePrompt by remember { mutableStateOf("") }
    var reportLoading by remember { mutableStateOf(false) }

    // 动态
    var dynamicText by remember { mutableStateOf("") }
    var dynamicPrompt by remember { mutableStateOf("") }

    // 视频
    var videoTitle by remember { mutableStateOf("") }
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var videoName by remember { mutableStateOf("") }
    var videoSize by remember { mutableStateOf(0L) }
    var videoDuration by remember { mutableStateOf(0) }
    var videoMime by remember { mutableStateOf("video/mp4") }

    // 互斥任务标识：ai-article-polish / ai-article-generate / ai-dynamic-* / article / article-draft / video
    var busyKey by remember { mutableStateOf("") }

    fun loadStatus() {
        statusLoading = true
        scope.launch {
            status = runCatching { marketApi.creatorStatus() }.getOrNull()
            statusLoading = false
        }
    }

    LaunchedEffect(Unit) { loadStatus() }

    fun errorText(err: Throwable): String = when (err) {
        is ApiException.Server -> err.msg
        is ApiException -> err.friendly()
        else -> err.message ?: "操作失败，请稍后重试"
    }

    fun runAi(kind: String, action: String) {
        if (busyKey.isNotBlank()) return
        val source = if (kind == "article") articleBody.trim() else dynamicText.trim()
        if (action == "polish" && source.isEmpty()) {
            toast(if (kind == "article") "请先填写文章正文，再让 AI 润色" else "请先填写动态内容，再让 AI 润色")
            return
        }
        val prompt = if (kind == "article") articlePrompt.trim() else dynamicPrompt.trim()
        busyKey = "$kind-$action"
        scope.launch {
            try {
                val res = marketApi.creatorAiCompose(
                    kind = kind,
                    action = action,
                    title = if (kind == "article") articleTitle.trim() else "",
                    content = source,
                    prompt = prompt,
                )
                if (kind == "article") {
                    if (res.title.isNotBlank()) articleTitle = res.title
                    articleBody = res.content
                } else {
                    dynamicText = res.content.take(3000)
                }
                toast(if (action == "polish") "AI 润色完成" else "AI 生成完成")
            } catch (err: Throwable) {
                toast(errorText(err))
            } finally {
                busyKey = ""
            }
        }
    }

    fun loadLatestReport() {
        if (busyKey.isNotBlank() || reportLoading) return
        reportLoading = true
        scope.launch {
            try {
                val preview = marketApi.creatorPreview()
                if (preview.title.isNotBlank()) articleTitle = preview.title.take(48)
                articleBody = preview.markdown
                toast("已载入最新量化分析文章")
            } catch (err: Throwable) {
                toast(errorText(err))
            } finally {
                reportLoading = false
            }
        }
    }

    fun publishArticle(asDraft: Boolean) {
        if (busyKey.isNotBlank()) return
        val title = articleTitle.trim()
        val body = articleBody.trim()
        if (title.isEmpty()) {
            toast("请填写文章标题")
            return
        }
        if (title.length > 48) {
            toast("文章标题最多 48 个字")
            return
        }
        if (body.isEmpty()) {
            toast("请填写文章正文")
            return
        }
        busyKey = if (asDraft) "article-draft" else "article"
        scope.launch {
            try {
                marketApi.creatorPublish(title = title, asDraft = asDraft, markdown = body)
                toast(if (asDraft) "已存为草稿" else "文章已发布")
            } catch (err: Throwable) {
                toast(errorText(err))
            } finally {
                busyKey = ""
            }
        }
    }

    fun publishDynamic() {
        if (busyKey.isNotBlank()) return
        val content = dynamicText.trim()
        if (content.isEmpty()) {
            toast("请填写动态内容")
            return
        }
        if (content.length > 3000) {
            toast("动态最多 3000 个字")
            return
        }
        busyKey = "dynamic"
        scope.launch {
            try {
                marketApi.creatorDynamic(content)
                toast("动态已发布")
            } catch (err: Throwable) {
                toast(errorText(err))
            } finally {
                busyKey = ""
            }
        }
    }

    fun inspectVideo(uri: Uri) {
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching {
                    var name = "video.mp4"
                    var size = 0L
                    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIdx >= 0) c.getString(nameIdx)?.let { if (it.isNotBlank()) name = it }
                            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                        }
                    }
                    val mime = context.contentResolver.getType(uri) ?: "video/mp4"
                    var durationSec = 0
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(context, uri)
                        val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        if (ms > 0) durationSec = ((ms + 999) / 1000).toInt()
                    } finally {
                        runCatching { mmr.release() }
                    }
                    Triple(name, size, Pair(mime, durationSec))
                }.getOrNull()
            }
            if (info == null) {
                toast("无法读取视频信息，请重新选择")
                return@launch
            }
            videoUri = uri
            videoName = info.first
            videoSize = info.second
            videoMime = info.third.first
            videoDuration = info.third.second
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (videoSize > 300L * 1024 * 1024) {
                toast("视频超过 300MB，请选择更小的视频")
            } else if (videoDuration <= 0) {
                toast("未识别到视频时长，发布前请重新选择视频")
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) inspectVideo(uri)
    }

    fun publishVideo() {
        if (busyKey.isNotBlank()) return
        val uri = videoUri
        if (uri == null) {
            toast("请先选择视频文件")
            return
        }
        val title = videoTitle.trim()
        if (title.length < 5 || title.length > 30) {
            toast("视频标题需 5~30 个字")
            return
        }
        if (videoDuration <= 0) {
            toast("未识别到视频时长，请重新选择视频")
            return
        }
        if (videoSize > 300L * 1024 * 1024) {
            toast("视频不能超过 300MB")
            return
        }
        busyKey = "video"
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("无法读取视频文件")
                }
                if (bytes.isEmpty()) throw IllegalStateException("视频文件为空")
                if (bytes.size > 300 * 1024 * 1024) throw IllegalStateException("视频不能超过 300MB")
                marketApi.creatorVideoPublish(
                    title = title,
                    durationSec = videoDuration,
                    fileName = videoName.ifBlank { "video.mp4" },
                    mimeType = videoMime,
                    bytes = bytes,
                )
                toast("视频已发布")
            } catch (err: Throwable) {
                toast(errorText(err))
            } finally {
                busyKey = ""
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .skGlow(p.accentInk)
            .statusBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Sk.pageH, vertical = 6.dp),
        ) {
            Text(
                "‹ 创作中心",
                style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                color = p.accentInk,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Text("创作中心", style = t.rowTitle, color = p.textHi, modifier = Modifier.align(Alignment.Center))
            Text(
                if (busyKey.isNotBlank()) "处理中…" else "刷新",
                style = t.sub.copy(fontWeight = FontWeight.SemiBold),
                color = if (busyKey.isNotBlank()) p.textLow else p.accentInk,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clip(RoundedCornerShape(50))
                    .clickable(enabled = busyKey.isBlank() && !statusLoading) { loadStatus() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = Sk.pageH)
                .padding(top = 4.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CreatorAccountCard(status = status, loading = statusLoading)

            SkSegmented(
                options = listOf("文章", "动态", "视频"),
                selectedIndex = tab,
                onSelect = { if (busyKey.isBlank()) tab = it },
            )

            when (tab) {
                0 -> ArticlePane(
                    title = articleTitle,
                    onTitle = { if (it.length <= 48) articleTitle = it },
                    body = articleBody,
                    onBody = { articleBody = it },
                    prompt = articlePrompt,
                    onPrompt = { if (it.length <= 600) articlePrompt = it },
                    busyKey = busyKey,
                    reportLoading = reportLoading,
                    onRunAi = { action -> runAi("article", action) },
                    onLoadLatest = { loadLatestReport() },
                    onDraft = { publishArticle(true) },
                    onPublish = { publishArticle(false) },
                )

                1 -> DynamicPane(
                    content = dynamicText,
                    onContent = { if (it.length <= 3000) dynamicText = it },
                    prompt = dynamicPrompt,
                    onPrompt = { if (it.length <= 600) dynamicPrompt = it },
                    busyKey = busyKey,
                    onRunAi = { action -> runAi("dynamic", action) },
                    onPublish = { publishDynamic() },
                )

                else -> VideoPane(
                    title = videoTitle,
                    onTitle = { if (it.length <= 30) videoTitle = it },
                    fileName = videoName,
                    fileSize = videoSize,
                    durationSec = videoDuration,
                    hasFile = videoUri != null,
                    busyKey = busyKey,
                    onPick = { videoPicker.launch(arrayOf("video/*")) },
                    onPublish = { publishVideo() },
                )
            }
        }
    }
}

@Composable
private fun CreatorAccountCard(status: CreatorStatusDto?, loading: Boolean) {
    val p = LocalPalette.current
    val t = SkType
    SkSurface(tint = when {
        status?.creatorOk == true -> p.accent
        status?.configured == true -> p.err
        else -> null
    }, tintAlpha = 0.08f, contentPadding = PaddingValues(14.dp)) {
        when {
            loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = p.accentInk)
                Spacer(Modifier.width(10.dp))
                Text("正在检查京东创作者中心登录态…", style = t.sub, color = p.textMid)
            }

            status?.creatorOk == true -> {
                Text(
                    "已连接京东创作者中心" + if (status.userName.isNotBlank()) " · ${status.userName}" else "",
                    style = t.body.copy(fontWeight = FontWeight.SemiBold),
                    color = p.textHi,
                )
                Spacer(Modifier.height(4.dp))
                Text("可直接发布文章、动态和视频；AI 能力沿用「设置 → AI」中配置的模型。", style = t.sub, color = p.textMid)
            }

            status?.configured == true -> {
                Text("京东创作者中心登录态不可用", style = t.body.copy(fontWeight = FontWeight.SemiBold), color = p.textHi)
                Spacer(Modifier.height(4.dp))
                Text(
                    status.message.ifBlank { "请在「设置 → 接口与密钥 → 京东创作者中心」重新保存 Cookie" },
                    style = t.sub,
                    color = p.textMid,
                )
            }

            else -> {
                Text("尚未配置京东创作者中心 Cookie", style = t.body.copy(fontWeight = FontWeight.SemiBold), color = p.textHi)
                Spacer(Modifier.height(4.dp))
                Text(
                    "请先到「设置 → 接口与密钥 → 京东创作者中心」保存已登录 creator.jr.jd.com 的 Cookie，再回到这里发布内容。",
                    style = t.sub,
                    color = p.textMid,
                )
            }
        }
    }
}

@Composable
private fun ArticlePane(
    title: String,
    onTitle: (String) -> Unit,
    body: String,
    onBody: (String) -> Unit,
    prompt: String,
    onPrompt: (String) -> Unit,
    busyKey: String,
    reportLoading: Boolean,
    onRunAi: (String) -> Unit,
    onLoadLatest: () -> Unit,
    onDraft: () -> Unit,
    onPublish: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val idle = busyKey.isBlank() && !reportLoading
    val aiBusy = busyKey.startsWith("article-") && !busyKey.endsWith("draft") && busyKey != "article"

    SkSurface(contentPadding = PaddingValues(14.dp)) {
        SkField(
            value = title,
            onValueChange = onTitle,
            placeholder = "输入文章标题（最多 48 字）",
            label = "文章标题",
            imeAction = ImeAction.Done,
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("正文（支持 Markdown）", style = t.label, color = p.textMid, modifier = Modifier.weight(1f))
            Text("${body.length} 字", style = t.label, color = p.textLow)
        }
        Spacer(Modifier.height(8.dp))
        CreatorTextArea(
            value = body,
            onValueChange = onBody,
            placeholder = "输入正文，或先用下方 AI 生成 / 润色、载入最新量化文章",
            height = 260.dp,
        )
        Spacer(Modifier.height(12.dp))
        SkField(
            value = prompt,
            onValueChange = onPrompt,
            placeholder = "如：结合最新行情写一篇风险提示文章（可选）",
            label = "AI 生成要求（可选）",
            imeAction = ImeAction.Done,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                SkButton(
                    text = "AI 润色",
                    onClick = { onRunAi("polish") },
                    style = SkButtonStyle.Secondary,
                    enabled = idle && body.isNotBlank(),
                    loading = busyKey == "article-polish",
                )
            }
            Box(Modifier.weight(1f)) {
                SkButton(
                    text = "AI 生成",
                    onClick = { onRunAi("generate") },
                    style = SkButtonStyle.Secondary,
                    enabled = idle,
                    loading = busyKey == "article-generate",
                )
            }
        }
        if (aiBusy) {
            Spacer(Modifier.height(8.dp))
            Text("AI 正在处理，长文可能需要几十秒，请稍候…", style = t.sub, color = p.textMid)
        }
        Spacer(Modifier.height(10.dp))
        SkButton(
            text = if (reportLoading) "正在载入…" else "载入最新量化分析文章",
            onClick = onLoadLatest,
            style = SkButtonStyle.Ghost,
            enabled = idle,
            loading = reportLoading,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                SkButton(
                    text = "存为草稿",
                    onClick = onDraft,
                    style = SkButtonStyle.Secondary,
                    enabled = idle && title.isNotBlank() && body.isNotBlank(),
                    loading = busyKey == "article-draft",
                )
            }
            Box(Modifier.weight(1f)) {
                SkButton(
                    text = "发布文章",
                    onClick = onPublish,
                    enabled = idle && title.isNotBlank() && body.isNotBlank(),
                    loading = busyKey == "article",
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("发布前会自动清理第三方平台名称、外链与表格，正文更适合手机阅读。", style = t.sub, color = p.textLow)
    }
}

@Composable
private fun DynamicPane(
    content: String,
    onContent: (String) -> Unit,
    prompt: String,
    onPrompt: (String) -> Unit,
    busyKey: String,
    onRunAi: (String) -> Unit,
    onPublish: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val idle = busyKey.isBlank()
    val aiBusy = busyKey.startsWith("dynamic-")

    SkSurface(contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("动态内容", style = t.label, color = p.textMid, modifier = Modifier.weight(1f))
            Text("${content.length}/3000", style = t.label, color = p.textLow)
        }
        Spacer(Modifier.height(8.dp))
        CreatorTextArea(
            value = content,
            onValueChange = onContent,
            placeholder = "分享一个观点或市场观察（纯文字，最多 3000 字）",
            height = 200.dp,
        )
        Spacer(Modifier.height(12.dp))
        SkField(
            value = prompt,
            onValueChange = onPrompt,
            placeholder = "如：聊聊金价回调时如何控制仓位（可选）",
            label = "AI 生成要求（可选）",
            imeAction = ImeAction.Done,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                SkButton(
                    text = "AI 润色",
                    onClick = { onRunAi("polish") },
                    style = SkButtonStyle.Secondary,
                    enabled = idle && content.isNotBlank(),
                    loading = busyKey == "dynamic-polish",
                )
            }
            Box(Modifier.weight(1f)) {
                SkButton(
                    text = "AI 生成",
                    onClick = { onRunAi("generate") },
                    style = SkButtonStyle.Secondary,
                    enabled = idle,
                    loading = busyKey == "dynamic-generate",
                )
            }
        }
        if (aiBusy) {
            Spacer(Modifier.height(8.dp))
            Text("AI 正在处理，请稍候…", style = t.sub, color = p.textMid)
        }
        Spacer(Modifier.height(12.dp))
        SkButton(
            text = "发布动态",
            onClick = onPublish,
            enabled = idle && content.isNotBlank(),
            loading = busyKey == "dynamic",
        )
        Spacer(Modifier.height(8.dp))
        Text("当前支持纯文字动态，发布前会自动清理第三方平台名称与链接。", style = t.sub, color = p.textLow)
    }
}

@Composable
private fun VideoPane(
    title: String,
    onTitle: (String) -> Unit,
    fileName: String,
    fileSize: Long,
    durationSec: Int,
    hasFile: Boolean,
    busyKey: String,
    onPick: () -> Unit,
    onPublish: () -> Unit,
) {
    val p = LocalPalette.current
    val t = SkType
    val idle = busyKey.isBlank()

    SkSurface(contentPadding = PaddingValues(14.dp)) {
        SkField(
            value = title,
            onValueChange = onTitle,
            placeholder = "输入视频标题（5~30 字）",
            label = "视频标题",
            imeAction = ImeAction.Done,
        )
        Spacer(Modifier.height(6.dp))
        Text("${title.length}/30", style = t.label, color = p.textLow)
        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Sk.fieldSurface(), Sk.shape(Sk.radiusField))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (hasFile) {
                    Text(fileName.ifBlank { "video.mp4" }, style = t.body.copy(fontWeight = FontWeight.SemiBold), color = p.textHi)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            if (fileSize > 0) append(String.format(Locale.ROOT, "%.1f MB", fileSize / 1024.0 / 1024.0))
                            if (fileSize > 0 && durationSec > 0) append(" · ")
                            if (durationSec > 0) append(String.format(Locale.ROOT, "%02d:%02d", durationSec / 60, durationSec % 60))
                        },
                        style = t.sub,
                        color = p.textMid,
                    )
                } else {
                    Text("尚未选择视频", style = t.body, color = p.textHi)
                    Spacer(Modifier.height(4.dp))
                    Text("支持 mp4 等常见格式，最大 300MB", style = t.sub, color = p.textMid)
                }
            }
            Spacer(Modifier.width(8.dp))
            SkButton(
                text = if (hasFile) "重选" else "选择视频",
                onClick = onPick,
                modifier = Modifier.width(104.dp),
                style = SkButtonStyle.Secondary,
                enabled = idle,
                fillWidth = true,
            )
        }
        Spacer(Modifier.height(12.dp))
        SkButton(
            text = "上传并发布视频",
            onClick = onPublish,
            enabled = idle && hasFile && title.isNotBlank() && durationSec > 0,
            loading = busyKey == "video",
        )
        if (busyKey == "video") {
            Spacer(Modifier.height(8.dp))
            Text("正在上传视频并发布，文件较大时需要几分钟，请保持页面打开…", style = t.sub, color = p.textMid)
        }
        Spacer(Modifier.height(8.dp))
        Text("视频由服务端代理上传到创作者中心，手机端无需额外配置。", style = t.sub, color = p.textLow)
    }
}

@Composable
private fun CreatorTextArea(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = SkType.body.copy(color = p.textHi),
        cursorBrush = SolidColor(p.accentInk),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .background(
                if (focused) Sk.mix(Sk.fieldSurface(), p.accent, 0.12f) else Sk.fieldSurface(),
                Sk.shape(Sk.radiusField),
            )
            .padding(14.dp)
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize()) {
                if (value.isEmpty()) {
                    Text(placeholder, style = SkType.body, color = p.textLow)
                }
                inner()
            }
        },
    )
}
