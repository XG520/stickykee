package cn.stickykee.nativeapp.ui.finance

import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Redeem
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.SouthWest
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinNoteSuggestion
import cn.stickykee.nativeapp.common.model.FinRecognizedItem
import cn.stickykee.nativeapp.common.model.FinTransaction
import cn.stickykee.nativeapp.common.model.FinTransactionInput
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.design.SkDateField
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 「记一笔」全屏页，UI 与 Web 套壳 `FinanceAddView.vue` 对齐：
 * 顶部标题 + 识图；中部支出/收入切换 + 分类九宫格（有子分类时弹层选择）；
 * 底部大金额 + 4 列计算器键盘 + 补充信息入口 + 保存。
 *
 * 分类只取启用了「记账」的那些（库存 / 购物清单共用同一套分类，由分类管理与各自页面
 * 的 module 开关决定可见性）；一条都没启用时退回全部，避免记不上账。
 *
 * 传入 [editing] 时进入编辑态：表单从这笔账目预填，保存走 PUT /finance/transactions/:id
 * （对齐 Web 端 `editTx` 的 `financeEditing` 预填 + 路由跳转）。
 */
@Composable
fun AddTransactionScreen(
    api: FinanceApi,
    onSaved: () -> Unit,
    editing: FinTransaction? = null,
    onManageCategories: () -> Unit = {},
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var type by remember { mutableStateOf(editing?.type ?: "expense") }
    // 非 CNY 时键盘代表原币金额，编辑时优先回填 orig_amount
    var keypad by remember {
        mutableStateOf(
            AmountKeypadState(
                amount = editing?.let { formatAmount(it.origAmount.takeIf { o -> o > 0 } ?: it.amount) } ?: "",
            ),
        )
    }
    var categories by remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    var accounts by remember { mutableStateOf<List<FinAccount>>(emptyList()) }
    var categoryId by remember { mutableStateOf(editing?.categoryId ?: 0L) }
    // 有子分类的父级点开的是底部弹层，不再在网格里插入面板（避免卡片被顶走、误点）
    var childSheet by remember { mutableStateOf<FinCategory?>(null) }
    var accountId by remember { mutableStateOf(editing?.accountId ?: 0L) }
    var date by remember { mutableStateOf(editing?.occurredAt?.take(10) ?: todayString()) }
    var time by remember { mutableStateOf(editing?.occurredAt?.let { occurredTime(it) } ?: clockTime()) }
    var note by remember { mutableStateOf(editing?.note ?: "") }
    var tags by remember { mutableStateOf(editing?.tags ?: "") }
    var currency by remember { mutableStateOf(editing?.currency ?: "CNY") }
    var fxRate by remember { mutableStateOf(editing?.takeIf { it.currency != "CNY" }?.let { trimRate(it.fxRate) } ?: "") }
    var payMethod by remember { mutableStateOf(editing?.payMethod ?: "") }
    var noteSuggestions by remember { mutableStateOf<List<FinNoteSuggestion>>(emptyList()) }
    var moreOpen by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<FinRecognizedItem>>(emptyList()) }
    var recognizing by remember { mutableStateOf(false) }
    var recognizeError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val categoryPick = remember(categories, type) { financePick(categories, type) }
    val topCategories = categoryPick.tops
    val flatCategories = remember(categories, type) {
        buildList {
            topCategories.forEach { c ->
                add(c)
                c.children.orEmpty().forEach { ch -> add(ch.copy(parentId = if (ch.parentId == 0L) c.id else ch.parentId)) }
            }
        }
    }
    val selectedCategory = flatCategories.firstOrNull { it.id == categoryId }
    val selectedPath = selectedCategory?.let { c ->
        val parent = topCategories.firstOrNull { it.id == c.parentId }
        if (parent != null && parent.id != c.id) "${parent.name} · ${c.name}" else c.name
    }.orEmpty()
    val accountName = accounts.firstOrNull { it.id == accountId }?.name ?: "未选账户"
    val cnyPreview = if (currency == "CNY") 0L else {
        val rate = fxRate.toDoubleOrNull() ?: 0.0
        val cents = AmountKeypad.cents(keypad.amount) ?: 0L
        if (rate > 0) Math.round(cents * rate) else 0L
    }

    fun defaultCategory(t: String): Long {
        val tops = financePick(categories, t).tops
        val preferred = tops.firstOrNull { it.name == "餐饮" } ?: tops.firstOrNull()
        val child = preferred?.children?.firstOrNull()
        return child?.id ?: preferred?.id ?: 0L
    }

    fun setType(next: String) {
        if (type == next) return
        type = next
        childSheet = null
        categoryId = defaultCategory(next)
        error = null
    }

    fun chooseCategory(c: FinCategory) {
        error = null
        if (c.children.isNullOrEmpty()) {
            categoryId = c.id
            childSheet = null
        } else {
            childSheet = c
        }
    }

    fun applyCandidate(c: FinRecognizedItem) {
        type = if (c.type == "income") "income" else "expense"
        keypad = AmountKeypadState(amount = formatAmount(c.amount))
        val exact = flatCategories.firstOrNull { it.name == c.category }
        val loose = flatCategories.firstOrNull { x ->
            c.category.isNotEmpty() && (x.name.contains(c.category) || c.category.contains(x.name))
        }
        (exact ?: loose)?.let { categoryId = it.id }
        if (c.note.isNotEmpty()) note = c.note
        if (c.tags.isNotEmpty()) tags = c.tags
        if (c.occurredAt.length >= 10) date = c.occurredAt.take(10)
        childSheet = null
        error = null
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            recognizing = true
            recognizeError = null
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("读取图片失败")
                val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
                val data = api.recognize(dataUrl) as? JsonObject
                val items = data?.get("items") as? JsonArray
                val parsed = items?.let {
                    stickyJson.decodeFromJsonElement(
                        kotlinx.serialization.builtins.ListSerializer(FinRecognizedItem.serializer()),
                        it,
                    )
                }.orEmpty()
                if (parsed.isEmpty()) {
                    recognizeError = "未识别到账目，可手动填写"
                } else {
                    candidates = parsed
                    applyCandidate(parsed.first())
                }
            } catch (e: Exception) {
                recognizeError = e.message ?: "识别失败"
            } finally {
                recognizing = false
            }
        }
    }

    fun save() {
        if (saving) return
        error = null
        val value = AmountKeypad.evalExpr(keypad.amount)
        if (value == null) {
            error = "请输入有效金额"
            return
        }
        val cents = Math.round(value * 100)
        if (cents <= 0) {
            error = "金额必须大于 0"
            return
        }
        var cnyCents = cents
        if (currency != "CNY") {
            val rate = fxRate.toDoubleOrNull()
            if (rate == null || rate <= 0) {
                error = "请填写汇率"
                moreOpen = true
                return
            }
            cnyCents = Math.round(cents * rate)
        }
        if (accountId == 0L) {
            error = "请选择账户"
            moreOpen = true
            return
        }
        if (date.isBlank()) {
            error = "请选择日期"
            moreOpen = true
            return
        }
        saving = true
        scope.launch {
            val target = editing
            runCatching {
                val input = FinTransactionInput(
                    type = type,
                    amount = cnyCents,
                    accountId = accountId,
                    categoryId = categoryId,
                    currency = currency,
                    origAmount = if (currency == "CNY") 0L else cents,
                    fxRate = if (currency == "CNY") 0.0 else fxRate.toDouble(),
                    note = note.trim(),
                    tags = tags.trim(),
                    payMethod = payMethod,
                    occurredAt = "$date $time",
                )
                // 编辑态走 PUT，新增走 POST；同一份表单数据，避免两条分支漂移
                if (target != null) api.updateTransaction(target.id, input) else api.createTransaction(input)
            }.onSuccess { onSaved() }.onFailure { error = it.message ?: "保存失败" }
            saving = false
        }
    }

    LaunchedEffect(Unit) {
        runCatching {
            accounts = api.listAccounts()
            categories = api.listCategories()
            if (categoryId == 0L) categoryId = defaultCategory(type)
            if (accountId == 0L) accountId = accounts.firstOrNull()?.id ?: 0L
        }.onFailure { error = it.message ?: "加载失败" }
    }

    LaunchedEffect(moreOpen, note) {
        if (!moreOpen) return@LaunchedEffect
        delay(300)
        runCatching { noteSuggestions = api.suggestNotes(note.trim(), 8) }
    }

    Box(Modifier.fillMaxSize().background(p.flatBackground)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // ---------- 头部 ----------
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButtonSlot(icon = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", onClick = onSaved)
                Spacer(Modifier.width(8.dp))
                // 标题只留一行：原来「记一笔 / 快速记一笔」上下重复同一件事
                Text(
                    text = if (editing != null) "编辑这一笔" else "记一笔",
                    style = t.fontMD.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.textHi),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(t.radiusPill))
                        .background(p.cardBg)
                        .border(1.dp, p.hairline, RoundedCornerShape(t.radiusPill))
                        .clickable(enabled = !recognizing) { imagePicker.launch("image/*") }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(16.dp), tint = p.textLow)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (recognizing) "识别中…" else "识图",
                        style = t.fontXS.copy(color = p.textLow),
                    )
                }
            }

            // ---------- 分类区（可滚动）----------
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                // 支出 / 收入 二选一（与 Web 一致，转账不在本页）
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.segmentTrack).padding(4.dp)) {
                    listOf("expense" to "支出", "income" to "收入").forEach { (value, label) ->
                        val on = type == value
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) p.cardBg else Color.Transparent)
                                .clickable { setType(value) }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (value == "expense") Icons.Outlined.SouthWest else Icons.Outlined.NorthEast,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (on) p.accent else p.textLow,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(label, style = t.fontMD.copy(color = if (on) p.textHi else p.textLow))
                        }
                    }
                }

                if (candidates.size > 1) {
                    Spacer(Modifier.height(12.dp))
                    Text("识别到 ${candidates.size} 笔，点选填入", style = t.fontXS.copy(color = p.textLow))
                    candidates.forEach { c ->
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(p.accentPale)
                                .border(1.dp, p.accent.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                .clickable { applyCandidate(c) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${if (c.type == "income") "收入" else "支出"} · ${c.category.ifEmpty { "未分类" }}${if (c.note.isEmpty()) "" else " · ${c.note}"}",
                                style = t.fontSM,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "¥${formatAmount(c.amount)}",
                                style = t.fontSM.copy(color = p.accent, fontWeight = FontWeight.Medium),
                            )
                        }
                    }
                }
                if (recognizeError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(recognizeError!!, style = t.fontSM.copy(color = p.err))
                }

                // 分类区标题：左边「分类」，右边当前选择 + 管理入口（分类是记账/库存/购物共用的一套）
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("分类", style = t.fontXS.copy(letterSpacing = 0.6.sp, color = p.textLow))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (categoryId != 0L && selectedPath.isNotEmpty()) selectedPath else "未选择",
                        style = t.fontXS.copy(color = if (categoryId != 0L) p.accentInk else p.textLow),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(p.cardBg)
                            .border(1.dp, p.hairline, RoundedCornerShape(50))
                            .clickable { onManageCategories() }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Tune, null, Modifier.size(13.dp), tint = p.textLow)
                        Spacer(Modifier.width(4.dp))
                        Text("管理", style = t.fontXS.copy(color = p.textLow))
                    }
                }

                if (categoryPick.fellBack) {
                    Text(
                        text = "还没有分类启用「记账」，暂显示全部",
                        style = t.fontXS.copy(color = p.warn),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                if (topCategories.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (type == "income") "还没有收入分类" else "还没有支出分类",
                            style = t.fontMD.copy(color = p.textHi),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "分类在记账 · 库存 · 购物清单之间共用，去分类管理里建一个",
                            style = t.fontXS.copy(color = p.textLow),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "去分类管理",
                            style = t.fontXS.copy(fontWeight = FontWeight.SemiBold, color = p.onAccent),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(p.accent)
                                .clickable { onManageCategories() }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }

                // 分类多的时候（几十条）一屏放不下，改成左右分页，每页 8 个
                if (topCategories.isNotEmpty()) {
                    val pages = topCategories.chunked(8)
                    val pagerState = rememberPagerState(pageCount = { pages.size })
                    Spacer(Modifier.height(8.dp))
                    HorizontalPager(
                        state = pagerState,
                        // 固定两行高度：翻到只有 1 条分类的那页时键盘不会跟着跳
                        modifier = Modifier.fillMaxWidth().height(184.dp),
                        pageSpacing = 0.dp,
                    ) { page ->
                        Column(Modifier.fillMaxWidth()) {
                            pages[page].chunked(4).forEachIndexed { rowIndex, row ->
                                if (rowIndex > 0) Spacer(Modifier.height(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { c ->
                                        CategoryTile(
                                            category = c,
                                            active = categoryId == c.id || c.children.orEmpty().any { it.id == categoryId },
                                            onClick = { chooseCategory(c) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    // 末尾补齐占位，保证每行 4 个等宽
                                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    if (pages.size > 1) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            repeat(pages.size) { i ->
                                val on = pagerState.currentPage == i
                                Box(
                                    Modifier
                                        .padding(horizontal = 2.dp)
                                        .size(width = if (on) 16.dp else 6.dp, height = 6.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(if (on) p.accent else p.hairline),
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 金额 + 键盘 + 操作 ----------
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (error != null) {
                    Text(error!!, style = t.fontSM.copy(color = p.err))
                    Spacer(Modifier.height(6.dp))
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = currencySymbol(currency),
                            style = t.fontMD.copy(color = if (type == "income") p.accent else p.textHi),
                        )
                        Text(
                            text = AmountKeypad.displayText(keypad),
                            style = t.fontXL.copy(fontSize = 40.sp, fontWeight = FontWeight.SemiBold, color = if (type == "income") p.accent else p.textHi),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(Modifier.size(width = 2.dp, height = 28.dp).background(p.accent))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        // 上方分段按钮已表明支出/收入，这里只补汇率与算式结果
                        text = buildList {
                            if (currency != "CNY" && cnyPreview > 0) add("≈ ¥${formatAmount(cnyPreview)}")
                            if (keypad.showResult && keypad.amount.isNotEmpty()) add(keypad.amount)
                            else if (AmountKeypad.isExpression(keypad.amount)) add("= ¥${formatAmount((AmountKeypad.cents(keypad.amount) ?: 0L))}")
                        }.joinToString(" · "),
                        style = t.fontXS.copy(color = p.textLow),
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(12.dp))
                KeypadRow(listOf(K("7"), K("8"), K("9"), K("⌫", style = KeyStyle.DELETE)), p, t) { keypad = AmountKeypad.press(keypad, it) }
                Spacer(Modifier.height(8.dp))
                KeypadRow(listOf(K("4"), K("5"), K("6"), K("+")), p, t) { keypad = AmountKeypad.press(keypad, it) }
                Spacer(Modifier.height(8.dp))
                KeypadRow(listOf(K("1"), K("2"), K("3"), K("−")), p, t) { keypad = AmountKeypad.press(keypad, it) }
                Spacer(Modifier.height(8.dp))
                KeypadRow(listOf(K("AC", style = KeyStyle.CLEAR), K("0"), K("."), K("=", style = KeyStyle.EQUALS)), p, t) { keypad = AmountKeypad.press(keypad, it) }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.cardBg)
                        .border(1.dp, p.hairline, RoundedCornerShape(12.dp))
                        .clickable { moreOpen = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(16.dp), tint = p.textLow)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$accountName · ${payMethodLabel(payMethod)} · $date",
                        style = t.fontXS.copy(color = p.textLow),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = p.textLow)
                }

                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 顶部已有返回箭头，这里不再放重复的「返回」按钮
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (saving) p.accent.copy(alpha = 0.5f) else p.accent)
                            .clickable(enabled = !saving) { save() }
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (saving) "保存中…" else if (editing != null) "保存修改" else "保存这一笔",
                            style = t.fontMD.copy(color = p.onAccent, fontWeight = FontWeight.Medium),
                        )
                        if (!saving) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = p.onAccent)
                        }
                    }
                }
            }
        }

        if (moreOpen) {
            MoreInfoSheet(
                p = p,
                t = t,
                accounts = accounts,
                accountId = accountId,
                onAccount = { accountId = it },
                date = date,
                onDate = { date = it },
                payMethod = payMethod,
                onPayMethod = { payMethod = it },
                note = note,
                onNote = { note = it },
                suggestions = noteSuggestions.filter { it.note != note.trim() },
                currency = currency,
                onCurrency = { currency = it },
                fxRate = fxRate,
                onFxRate = { fxRate = it },
                tags = tags,
                onTags = { tags = it },
                onDismiss = { moreOpen = false },
            )
        }

        // 有子分类的父级：底部弹层选择（父级本身 / 子分类 / 去编辑分类）
        childSheet?.let { parent ->
            CategoryChildrenSheet(
                parent = parent,
                selectedId = categoryId,
                onSelect = { picked ->
                    categoryId = picked.id
                    childSheet = null
                    error = null
                },
                onDismiss = { childSheet = null },
                onManage = {
                    childSheet = null
                    onManageCategories()
                },
            )
        }
    }
}

// ---------- 分类磁贴 ----------

@Composable
private fun CategoryTile(
    category: FinCategory,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val hasChildren = !category.children.isNullOrEmpty()
    Box(
        modifier = modifier
            .height(88.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) p.accentPale else p.cardBg)
            .border(1.dp, if (active) p.accent else p.hairline, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(top = 10.dp, bottom = 8.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (active) p.accent else p.segmentTrack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = financeCategoryIcon(category.icon),
                    contentDescription = null,
                    modifier = Modifier.size(21.dp),
                    tint = if (active) p.onAccent else p.textMid,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = category.name,
                style = t.fontXS.copy(color = p.textHi),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val indicator = when {
            active -> Icons.Outlined.CheckCircle to p.accent
            hasChildren -> Icons.Outlined.ExpandMore to p.textLow
            else -> null
        }
        if (indicator != null) {
            Icon(
                imageVector = indicator.first,
                contentDescription = null,
                modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(14.dp),
                tint = indicator.second,
            )
        }
    }
}

// ---------- 键盘 ----------

private enum class KeyStyle { NORMAL, DELETE, CLEAR, EQUALS }
private data class K(val label: String, val style: KeyStyle = KeyStyle.NORMAL)

@Composable
private fun KeypadRow(
    keys: List<K>,
    p: cn.stickykee.nativeapp.ui.theme.Palette,
    t: DesignTokens,
    onPress: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { key ->
            val (bg, border, fg) = when (key.style) {
                KeyStyle.DELETE -> Triple(p.cardBg, p.hairline, p.textLow)
                KeyStyle.CLEAR -> Triple(p.err.copy(alpha = 0.08f), p.err.copy(alpha = 0.35f), p.err)
                KeyStyle.EQUALS -> Triple(p.cardBg, p.accent.copy(alpha = 0.45f), p.accent)
                KeyStyle.NORMAL -> Triple(p.cardBg, p.hairline, p.textHi)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(14.dp))
                    .clickable { onPress(if (key.label == "⌫") "del" else if (key.label == "AC") "clear" else if (key.label == "−") "-" else key.label) },
                contentAlignment = Alignment.Center,
            ) {
                if (key.label == "⌫") {
                    Icon(Icons.AutoMirrored.Outlined.Backspace, "删除", Modifier.size(20.dp), tint = fg)
                } else {
                    Text(
                        text = key.label,
                        style = if (key.style == KeyStyle.CLEAR) t.fontMD.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg)
                        else t.fontXL.copy(fontSize = 19.sp, fontWeight = FontWeight.Medium, color = fg),
                    )
                }
            }
        }
    }
}

// ---------- 补充信息 Sheet ----------

@Composable
private fun MoreInfoSheet(
    p: cn.stickykee.nativeapp.ui.theme.Palette,
    t: DesignTokens,
    accounts: List<FinAccount>,
    accountId: Long,
    onAccount: (Long) -> Unit,
    date: String,
    onDate: (String) -> Unit,
    payMethod: String,
    onPayMethod: (String) -> Unit,
    note: String,
    onNote: (String) -> Unit,
    suggestions: List<FinNoteSuggestion>,
    currency: String,
    onCurrency: (String) -> Unit,
    fxRate: String,
    onFxRate: (String) -> Unit,
    tags: String,
    onTags: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // 弹层打开期间接管系统返回：先关闭补充信息 Sheet，不穿透退栈。
    BackHandler { onDismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.scrim)
            .clickable(enabled = true, indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { onDismiss() },
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(p.cardBg)
                .padding(20.dp)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("补充信息", style = t.fontLG.copy(fontWeight = FontWeight.SemiBold, color = p.textHi), modifier = Modifier.weight(1f))
                IconButtonSlot(icon = Icons.Outlined.Close, contentDescription = "关闭", onClick = onDismiss)
            }
            Spacer(Modifier.height(12.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("账户", style = t.fontXS.copy(color = p.textLow))
                    Spacer(Modifier.height(4.dp))
                    DropdownField(
                        text = accounts.firstOrNull { it.id == accountId }?.name ?: "未选账户",
                        options = accounts.map { it.name to it.id },
                        onSelect = onAccount,
                        p = p, t = t,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text("日期", style = t.fontXS.copy(color = p.textLow))
                    Spacer(Modifier.height(4.dp))
                    SkDateField(value = date, onValueChange = onDate)
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("支付方式", style = t.fontXS.copy(color = p.textLow))
            Spacer(Modifier.height(6.dp))
            val payOptions = listOf("" to "不记录", "alipay" to "支付宝", "wechat" to "微信支付", "bankcard" to "银行卡", "credit" to "信用卡", "cash" to "现金", "other" to "其他")
            payOptions.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (value, label) ->
                        AddChip(label, payMethod == value, p, t, Modifier.weight(1f)) { onPayMethod(value) }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            Spacer(Modifier.height(6.dp))
            Text("备注", style = t.fontXS.copy(color = p.textLow))
            Spacer(Modifier.height(4.dp))
            LineField(note, onNote, p, t)
            if (suggestions.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("历史备注", style = t.fontXS.copy(color = p.textLow))
                Spacer(Modifier.height(6.dp))
                suggestions.take(8).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { s ->
                            AddChip(
                                label = if (s.count > 1) "${s.note} ×${s.count}" else s.note,
                                selected = false,
                                p = p, t = t,
                                modifier = Modifier.weight(1f),
                                onClick = { onNote(s.note) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("币种", style = t.fontXS.copy(color = p.textLow))
                    Spacer(Modifier.height(4.dp))
                    DropdownFieldText(
                        text = currency,
                        options = listOf("CNY", "USD", "EUR", "JPY", "HKD", "GBP").map { it to it },
                        onSelect = onCurrency,
                        p = p, t = t,
                    )
                }
                if (currency != "CNY") {
                    Column(Modifier.weight(1f)) {
                        Text("汇率（1 $currency = ? 元）", style = t.fontXS.copy(color = p.textLow))
                        Spacer(Modifier.height(4.dp))
                        LineField(fxRate, onFxRate, p, t)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("标签（逗号分隔）", style = t.fontXS.copy(color = p.textLow))
            Spacer(Modifier.height(4.dp))
            LineField(tags, onTags, p, t)

            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.accent)
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center,
            ) {
                Text("完成", style = t.fontMD.copy(color = p.onAccent, fontWeight = FontWeight.Medium))
            }
        }
    }
}

@Composable
private fun LineField(value: String, onValue: (String) -> Unit, p: cn.stickykee.nativeapp.ui.theme.Palette, t: DesignTokens) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(p.segmentTrack)
            .border(1.dp, p.hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = t.fontMD.copy(color = p.textHi),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun DropdownField(
    text: String,
    options: List<Pair<String, Long>>,
    onSelect: (Long) -> Unit,
    p: cn.stickykee.nativeapp.ui.theme.Palette,
    t: DesignTokens,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(p.segmentTrack)
                .border(1.dp, p.hairline, RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = t.fontMD.copy(color = p.textHi), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = p.textLow)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (label, id) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onSelect(id); expanded = false },
                )
            }
        }
    }
}

@Composable
private fun DropdownFieldText(
    text: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    p: cn.stickykee.nativeapp.ui.theme.Palette,
    t: DesignTokens,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(p.segmentTrack)
                .border(1.dp, p.hairline, RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = t.fontMD.copy(color = p.textHi), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = p.textLow)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (label, id) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onSelect(id); expanded = false },
                )
            }
        }
    }
}

@Composable
private fun AddChip(
    label: String,
    selected: Boolean,
    p: cn.stickykee.nativeapp.ui.theme.Palette,
    t: DesignTokens,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(t.radiusPill))
            .background(if (selected) p.accent else p.segmentTrack)
            .border(1.dp, if (selected) p.accent else p.hairline, RoundedCornerShape(t.radiusPill))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = t.fontXS.copy(color = if (selected) p.onAccent else p.textMid),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------- 纯展示格式化 ----------

private fun todayString(): String =
    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))

private fun clockTime(): String =
    LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

/** 编辑态保留这笔账目原本的时刻（RFC3339 的 HH:mm），改日期时不会把时间重置成「现在」 */
private fun occurredTime(occurredAt: String): String =
    if (occurredAt.length >= 16) occurredAt.substring(11, 16) else clockTime()

/** 汇率回填：1.0 显示为「1」，避免编辑时输入框带着多余的 .0 */
private fun trimRate(rate: Double): String =
    if (rate % 1.0 == 0.0) rate.toLong().toString() else rate.toString()

private fun currencySymbol(code: String): String = when (code) {
    "CNY" -> "¥"
    "USD" -> "$"
    "EUR" -> "€"
    "JPY" -> "JP¥"
    "HKD" -> "HK$"
    "GBP" -> "£"
    else -> code
}

private fun payMethodLabel(key: String): String = when (key) {
    "alipay" -> "支付宝"
    "wechat" -> "微信支付"
    "bankcard" -> "银行卡"
    "credit" -> "信用卡"
    "cash" -> "现金"
    "other" -> "其他"
    else -> "支付方式"
}

/** 其他财务页共用的元→分转换（保留原有语义）。 */
internal fun yuanToFen(yuan: String): Long {
    val trimmed = yuan.trim()
    if (trimmed.isEmpty()) return 0L
    val sign = if (trimmed.startsWith("-")) -1L else 1L
    val abs = trimmed.removePrefix("-").removePrefix("+")
    val parts = abs.split(".")
    val integerPart = parts[0].toLongOrNull() ?: 0L
    val fractionPart = (parts.getOrNull(1) ?: "0").padEnd(2, '0').take(2)
    val fractionValue = fractionPart.toLongOrNull() ?: 0L
    return sign * (integerPart * 100 + fractionValue)
}

/** Web: (cents / 100).toFixed(2).replace(/\.?0+$/, '') || '0' */
private fun formatAmount(cents: Long): String {
    val s = String.format(Locale.US, "%.2f", cents / 100.0).replace(Regex("\\.?0+$"), "")
    return s.ifEmpty { "0" }
}

/** 分类图标：与分类管理、库存共用同一张字形表（见 CategoryKit.skCategoryIcon） */
private fun financeCategoryIcon(name: String): ImageVector = skCategoryIcon(name)
