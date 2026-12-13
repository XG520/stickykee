package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.common.model.FinCategoryInput
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkButton
import cn.stickykee.nativeapp.ui.design.SkEmpty
import cn.stickykee.nativeapp.ui.design.SkField
import cn.stickykee.nativeapp.ui.design.SkHero
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkIconButton
import cn.stickykee.nativeapp.ui.design.SkPage
import cn.stickykee.nativeapp.ui.design.SkPickerAction
import cn.stickykee.nativeapp.ui.design.SkPickerCard
import cn.stickykee.nativeapp.ui.design.SkSearchField
import cn.stickykee.nativeapp.ui.design.SkSectionLabel
import cn.stickykee.nativeapp.ui.design.SkSegmented
import cn.stickykee.nativeapp.ui.design.SkSelectField
import cn.stickykee.nativeapp.ui.design.SkSheet
import cn.stickykee.nativeapp.ui.design.SkSwitch
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/**
 * 分类管理。
 *
 * 一套分类同时服务记账 / 库存 / 购物清单，页面上用三种颜色的小徽标标出归属，
 * 编辑面板里三个开关直接决定"这条分类在哪些功能里出现"：
 *  - 记账        → module_finance，决定记一笔的分类网格里有没有它；
 *  - 库存·购物    → module_inventory，库存物品与购物清单读的是同一个开关；
 *  - 计划        → module_plan，周期账单 / 预算等计划类功能读它。
 *
 * 删除已用过的分类时会先要求选一个迁移目标，避免把流水变成"未分类"。
 */
@Composable
fun CategoriesScreen(
    api: FinanceApi,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()

    var tree by remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var typeTab by remember { mutableStateOf(0) }
    var editing by remember { mutableStateOf<FinCategory?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<FinCategory?>(null) }

    val typeOfTab = listOf("expense", "income", "transfer")[typeTab]

    suspend fun load() {
        loading = true
        loadError = null
        runCatching { api.listCategories() }
            .onSuccess { tree = it }
            .onFailure { loadError = it.message ?: "加载分类失败" }
        loading = false
    }

    LaunchedEffect(Unit) { load() }

    val sameType = remember(tree, typeOfTab) { tree.filter { it.type == typeOfTab } }
    val filtered = remember(sameType, query) {
        val q = query.trim()
        if (q.isEmpty()) sameType else sameType.filter { c ->
            c.name.contains(q, ignoreCase = true) ||
                c.children.orEmpty().any { it.name.contains(q, ignoreCase = true) }
        }
    }
    val moduleCounts = remember(sameType) {
        Triple(
            sameType.count { it.moduleFinance },
            sameType.count { it.moduleInventory },
            sameType.count { it.modulePlan },
        )
    }

    SkPage {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            SkHero(
                title = "分类管理",
                subtitle = "记账 · 库存 · 购物清单 共用一套分类",
                onBack = onBack,
                actions = {
                    SkIconButton(
                        icon = Icons.Outlined.Add,
                        contentDescription = "新建分类",
                        onClick = {
                            editing = null
                            editorOpen = true
                        },
                    )
                },
            )

            Column(Modifier.fillMaxWidth().padding(horizontal = Sk.pageH)) {
                Spacer(Modifier.height(6.dp))
                SkSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索分类",
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                SkSegmented(
                    options = listOf("支出", "收入", "转账"),
                    selectedIndex = typeTab,
                    onSelect = { typeTab = it },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                // 三个模块的启用数：一眼看出这套分类在别的功能里能不能用
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "记账 ${moduleCounts.first} · 库存·购物 ${moduleCounts.second} · 计划 ${moduleCounts.third}",
                        style = SkType.label,
                        color = p.textLow,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            when {
                loading -> Box(Modifier.fillMaxSize()) {
                    Text("加载中…", style = SkType.sub, color = p.textMid, modifier = Modifier.align(Alignment.Center))
                }

                loadError != null -> SkEmpty(
                    title = "加载失败",
                    hint = loadError,
                    icon = Icons.Outlined.Search,
                    actionLabel = "重试",
                    onAction = { scope.launch { load() } },
                    modifier = Modifier.fillMaxSize(),
                )

                filtered.isEmpty() -> SkEmpty(
                    title = if (query.isBlank()) "还没有${categoryTypeLabel(typeOfTab)}分类" else "没有匹配的分类",
                    hint = if (query.isBlank()) "新建一条，记账、库存、购物清单会一起用上" else null,
                    icon = Icons.Outlined.Add,
                    actionLabel = if (query.isBlank()) "新建分类" else null,
                    onAction = if (query.isBlank()) {
                        { editing = null; editorOpen = true }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = Sk.pageH,
                        end = Sk.pageH,
                        top = 4.dp,
                        bottom = 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { category ->
                        CategoryGroup(
                            category = category,
                            onEdit = { cat -> editing = cat; editorOpen = true },
                            onDelete = { cat -> deleteTarget = cat },
                        )
                    }
                }
            }
        }
    }

    if (editorOpen) {
        CategoryEditorSheet(
            api = api,
            tree = tree,
            editing = editing,
            defaultType = typeOfTab,
            onDismiss = { editorOpen = false },
            onSaved = {
                editorOpen = false
                scope.launch { load() }
            },
            onRequestDelete = { cat ->
                editorOpen = false
                deleteTarget = cat
            },
        )
    }

    deleteTarget?.let { target ->
        DeleteCategoryCard(
            api = api,
            tree = tree,
            target = target,
            onDismiss = { deleteTarget = null },
            onDeleted = {
                deleteTarget = null
                scope.launch { load() }
            },
        )
    }
}

/** 一行 = 一条顶级分类 + 它的子分类；父行与子行共用同一套模块徽标 */
@Composable
private fun CategoryGroup(
    category: FinCategory,
    onEdit: (FinCategory) -> Unit,
    onDelete: (FinCategory) -> Unit,
) {
    val p = LocalPalette.current
    val children = category.children.orEmpty()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Sk.shape(Sk.radiusCard))
            .background(Sk.surface())
            .padding(vertical = 4.dp),
    ) {
        CategoryLine(
            category = category,
            isChild = false,
            childCount = children.size,
            onClick = { onEdit(category) },
        )
        children.forEach { child ->
            Row(
                Modifier.fillMaxWidth().padding(start = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.SubdirectoryArrowRight,
                    contentDescription = null,
                    tint = p.textLow,
                    modifier = Modifier.size(14.dp),
                )
                CategoryLine(
                    category = child,
                    isChild = true,
                    childCount = 0,
                    onClick = { onEdit(child) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (children.isEmpty()) {
            Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
private fun CategoryLine(
    category: FinCategory,
    isChild: Boolean,
    childCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .skPressable(scaleTo = 0.99f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkIconBadge(
            icon = skCategoryIcon(category.icon),
            tone = if (isChild) p.textMid else p.accentInk,
            size = if (isChild) 30.dp else 36.dp,
            glyphSize = if (isChild) 16.dp else 19.dp,
            solid = !isChild,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = category.name,
                style = if (isChild) SkType.body else SkType.rowTitle,
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CatModuleBadges(category)
                val usage = category.usage
                if (usage > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text("$usage 笔", style = SkType.label, color = p.textLow)
                }
                if (childCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text("$childCount 个子分类", style = SkType.label, color = p.textLow)
                }
            }
        }
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = p.textLow)
    }
}

/** 新建 / 编辑分类：三个模块归属就是三个开关 */
@Composable
private fun CategoryEditorSheet(
    api: FinanceApi,
    tree: List<FinCategory>,
    editing: FinCategory?,
    defaultType: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onRequestDelete: (FinCategory) -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(editing?.name ?: "") }
    var type by remember { mutableStateOf(editing?.type ?: defaultType) }
    var parentId by remember { mutableStateOf(editing?.parentId ?: 0L) }
    var budget by remember { mutableStateOf(fenToYuanText(editing?.monthlyBudget ?: 0L)) }
    var mFinance by remember { mutableStateOf(editing?.moduleFinance ?: true) }
    var mInventory by remember { mutableStateOf(editing?.moduleInventory ?: false) }
    var mPlan by remember { mutableStateOf(editing?.modulePlan ?: false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val isChild = editing != null && editing.parentId != 0L
    val parentOptions = remember(tree, editing, type) {
        buildList {
            add("顶级分类")
            tree.filter { it.type == type && it.parentId == 0L && it.id != editing?.id }
                .sortedBy { it.sort }
                .forEach { add(it.name) }
        }
    }
    val parentLabel = if (parentId == 0L) "顶级分类"
    else tree.firstOrNull { it.id == parentId }?.name ?: "顶级分类"

    SkSheet(
        title = if (editing == null) "新建分类" else "编辑分类",
        subtitle = "改动会同时影响记账、库存与购物清单",
        onDismiss = onDismiss,
        footer = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (editing != null) {
                    Text(
                        text = "删除",
                        style = SkType.button.copy(fontWeight = FontWeight.SemiBold),
                        color = p.err,
                        modifier = Modifier
                            .clip(CircleShape)
                            .skPressable(scaleTo = 0.94f) { onRequestDelete(editing) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                SkButton(
                    text = if (saving) "保存中…" else "保存分类",
                    fillWidth = false,
                    modifier = Modifier.weight(1f),
                    enabled = name.isNotBlank() && !saving,
                    onClick = {
                    scope.launch {
                        saving = true
                        error = null
                        val payload = FinCategoryInput(
                            name = name.trim(),
                            type = type,
                            parentId = parentId,
                            icon = editing?.icon ?: "",
                            sort = editing?.sort ?: 0,
                            monthlyBudget = yuanTextToFen(budget),
                            moduleFinance = mFinance,
                            moduleInventory = mInventory,
                            modulePlan = mPlan,
                        )
                        runCatching {
                            if (editing == null) api.createCategory(payload)
                            else api.updateCategory(editing.id, payload)
                        }.onSuccess {
                            saving = false
                            onSaved()
                        }.onFailure {
                            saving = false
                            error = it.message ?: "保存失败"
                        }
                    }
                    },
                )
            }
        },
    ) {
        SkField(
            value = name,
            onValueChange = { name = it },
            placeholder = "分类名，如 餐饮 / 日用品",
            label = "名称",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Text("类型", style = SkType.label, color = p.textMid)
        Spacer(Modifier.height(6.dp))
        SkSegmented(
            options = listOf("支出", "收入", "转账"),
            selectedIndex = listOf("expense", "income", "transfer").indexOf(type).coerceAtLeast(0),
            onSelect = {
                type = listOf("expense", "income", "transfer")[it]
                if (!isChild) parentId = 0L
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        if (isChild) {
            Text(
                text = "父分类：${tree.firstOrNull { it.id == parentId }?.name ?: "顶级"}（子分类不可改父级）",
                style = SkType.label,
                color = p.textLow,
            )
        } else {
            SkSelectField(
                value = parentLabel,
                options = parentOptions,
                onSelect = { label ->
                    parentId = if (label == "顶级分类") 0L
                    else tree.firstOrNull { it.type == type && it.name == label }?.id ?: 0L
                },
                label = "父分类",
                placeholder = "顶级分类",
            )
        }
        Spacer(Modifier.height(12.dp))
        SkField(
            value = budget,
            onValueChange = { budget = it.filter { c -> c.isDigit() || c == '.' } },
            placeholder = "0",
            label = "月度预算（元，可留空）",
            keyboardType = KeyboardType.Decimal,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(16.dp))
        SkSectionLabel(text = "在哪些功能里出现")
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Sk.shape(Sk.radiusInner))
                .background(Sk.surfaceHigh()),
        ) {
            SkSwitchRow(
                title = "记账",
                sub = "记一笔的分类网格",
                checked = mFinance,
                onCheckedChange = { mFinance = it },
            )
            SkSwitchRow(
                title = "库存 · 购物清单",
                sub = "库存物品与购物清单的分类（同一个开关）",
                checked = mInventory,
                onCheckedChange = { mInventory = it },
            )
            SkSwitchRow(
                title = "计划",
                sub = "周期账单 / 预算等计划功能",
                checked = mPlan,
                onCheckedChange = { mPlan = it },
            )
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error!!, style = SkType.label, color = p.err)
        }
    }
}

@Composable
private fun SkSwitchRow(
    title: String,
    sub: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = SkType.rowTitle, color = p.textHi)
            Spacer(Modifier.height(2.dp))
            Text(sub, style = SkType.label, color = p.textLow)
        }
        SkSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 删除确认：已用过的分类要求选迁移目标，避免流水变「未分类」 */
@Composable
private fun DeleteCategoryCard(
    api: FinanceApi,
    tree: List<FinCategory>,
    target: FinCategory,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val siblings = remember(tree, target) {
        val sameType = tree.filter { it.type == target.type && it.id != target.id && it.parentId == 0L }
        buildList {
            sameType.forEach { add(it.name) }
            sameType.forEach { parent -> parent.children.orEmpty().forEach { add("${parent.name} / ${it.name}") } }
        }
    }
    var migrateTo by remember { mutableStateOf(if (siblings.isEmpty()) "" else siblings.first()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val needMigrate = target.usage > 0 && siblings.isNotEmpty()

    SkPickerCard(
        title = "删除分类",
        onDismiss = onDismiss,
        footer = {
            SkPickerAction(text = "取消", onClick = onDismiss)
            Spacer(Modifier.weight(1f))
            SkPickerAction(
                text = if (busy) "处理中…" else "删除",
                primary = true,
                onClick = {
                    if (busy) return@SkPickerAction
                    scope.launch {
                        busy = true
                        error = null
                        runCatching {
                            if (needMigrate) {
                                val target2 = tree.firstOrNull { it.type == target.type && it.parentId == 0L && it.name == migrateTo.split(" / ").first() }
                                val child = target2?.children.orEmpty().firstOrNull { migrateTo.endsWith(it.name) }
                                val destId = child?.id ?: target2?.id ?: 0L
                                if (destId != 0L) api.migrateCategory(target.id, destId)
                            }
                            api.deleteCategory(target.id)
                        }.onSuccess {
                            busy = false
                            onDeleted()
                        }.onFailure {
                            busy = false
                            error = it.message ?: "删除失败"
                        }
                    }
                },
            )
        },
    ) {
        Text(
            text = "确认删除「${target.name}」？删除后不可恢复。",
            style = SkType.body,
            color = p.textHi,
        )
        if (needMigrate) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "这条分类已被 ${target.usage} 笔账目使用，删除前把账目移到：",
                style = SkType.label,
                color = p.textMid,
            )
            Spacer(Modifier.height(8.dp))
            SkSelectField(
                value = migrateTo,
                options = siblings,
                onSelect = { migrateTo = it },
                placeholder = "选择迁移目标",
            )
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error!!, style = SkType.label, color = p.err)
        }
    }
}

// ---------- 小工具 ----------

private fun fenToYuanText(fen: Long): String {
    if (fen == 0L) return ""
    val yuan = fen / 100
    val cent = fen % 100
    return if (cent == 0L) yuan.toString() else "$yuan.${cent.toString().padStart(2, '0')}"
}

private fun yuanTextToFen(text: String): Long {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return 0L
    val parts = trimmed.split(".")
    val yuan = parts.getOrNull(0)?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
    val cent = parts.getOrNull(1)?.take(2)?.padEnd(2, '0')?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
    return yuan * 100 + cent
}
