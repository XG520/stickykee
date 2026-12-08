package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import import androidx.compose.material.icons.automirrored.filled.ArrowBack
import import androidx.compose.material.icons.filled.Add
import import androidx.compose.material.icons.filled.Delete
import import androidx.compose.material.icons.filled.Edit
import import androidx.compose.material.icons.filled.Star
import import cn.stickykee.nativeapp.common.api.FinanceApi
import import cn.stickykee.nativeapp.common.model.FinCategory
import import cn.stickykee.nativeapp.common.model.FinCategoryInput
import import cn.stickykee.nativeapp.ui.components.Chip
import import cn.stickykee.nativeapp.ui.components.ChipTone
import import cn.stickykee.nativeapp.ui.components.EmptyState
import import cn.stickykee.nativeapp.ui.components.GlassCard
import import cn.stickykee.nativeapp.ui.components.GlassField
import import cn.stickykee.nativeapp.ui.components.GlassTopBar
import import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import import cn.stickykee.nativeapp.ui.components.ListItemRow
import import cn.stickykee.nativeapp.ui.components.PrimaryButton
import import cn.stickykee.nativeapp.ui.components.SecondaryButton
import import cn.stickykee.nativeapp.ui.components.SectionHeader
import import cn.stickykee.nativeapp.ui.theme.DesignTokens
import import cn.stickykee.nativeapp.ui.theme.LocalPalette
import import kotlinx.coroutines.launch



@Composable
fun CategoriesScreen(
    api: FinanceApi,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val scope = rememberCoroutineScope()
    val tree = remember { mutableStateOf<List<FinCategory>>(emptyList()) }
    val loading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val showSheet = remember { mutableStateOf(false) }
    val editingCategory = remember { mutableStateOf<FinCategory?>(null) }
    val deleteTarget = remember { mutableStateOf<FinCategory?>(null) }

    val name = remember { mutableStateOf("") }
    val type = remember { mutableStateOf("expense") }
    val parentId = remember { mutableStateOf(0L) }
    val budgetYuan = remember { mutableStateOf("") }
    val showParentMenu = remember { mutableStateOf(false) }

    suspend fun load() {
        loading.value = true
        error.value = null
        try {
            tree.value = api.listCategories()
        } catch (e: Exception) {
            error.value = e.message ?: "加载分类失败"
        } finally {
            loading.value = false
        }
    }

    LaunchedEffect(Unit) { load() }

    LaunchedEffect(showSheet.value) {
        if (showSheet.value) {
            val cat = editingCategory.value
            name.value = cat?.name ?: ""
            type.value = cat?.type ?: "expense"
            parentId.value = cat?.parentId ?: 0L
            budgetYuan.value = formatFenToYuan(cat?.monthlyBudget ?: 0L)
            showParentMenu.value = false
        }
    }

    val parentOptions = tree.value.filter { it.parentId == 0L && it.id != editingCategory.value?.id }
    val isChildEdit = editingCategory.value?.parentId != 0L
    val parentName = if (parentId.value == 0L) "顶级" else tree.value.firstOrNull { it.id == parentId.value }?.name ?: "顶级"

  FQ-> Scaffold in 
    Scaffold(
        containerColor = p.bgBase,
        topBar = {
            GlassTopBar(
                title = "分类管理",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                    )
                },
                actionsContent = {
                    IconButtonSlot(
                        icon = Icons.Filled.Add,
                        contentDescription = "新增顶级分类",
                        onClick = {
                            editingCategory.value = null
                            showSheet.value = true
                        },
                    )
                },
            )
        },
    ) { padding ->
        when {
            loading.value -> Box(Modifier.fillMaxSize().padding(padding)) {
                Text(
                    text = "加载中…",
                    style = t.fontMD.copy(color = p.textMid),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            error.value != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    title = "加载失败",
                    hint = error.value!!,
                    actionLabel = "重试",
                    onAction = { scope.launch { load() } },
                    modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(t.space3),
            ) {
                listOf("expense", "income", "transfer").forEach { groupType ->
                    val group = tree.value.filter { it.type == groupType }
                    if (group.isNotEmpty()) {
                        item {
                            SectionHeader(title = typeLabel(groupType))
                        }
                        items(group) { category ->
                            CategoryCard(
                                category = category,
                                onEdit = { cat ->
                                    editingCategory.value = cat
                                    showSheet.value = true
                                },
                                onDelete = { cat -> deleteTarget.value = cat },
                            )
                        }
                    }
                }
                if (tree.value.isEmpty()) {
                    item {
                        EmptyState(
                            title = "暂无分类",
                            hint = "点击右上角 + 新建第一个分类",
                            actionLabel = "新建分类",
                            onAction = {
                                editingCategory.value = null
                                showSheet.value = true
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = t.space4),
                        )
                    }
                }
            }
        }
    }

    if (showSheet.value) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(t.space3),
        ) {
            GlassField(
                value = name.value,
                onValueChange = { name.value = it },
                placeholder = "分类名",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space2))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(t.space1),
            ) {
                Chip(
                    text = "支出",
                    selected = type.value == "expense",
                    onClick = { type.value = "expense" },
                    tone = if (type.value == "expense") ChipTone.Accent else ChipTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
                Chip(
                    text = "收入",
                    selected = type.value == "income",
                    onClick = { type.value = "income" },
                    tone = if (type.value == "income") ChipTone.Ok else ChipTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
                Chip(
                    text = "转账",
                    selected = type.value == "transfer",
                    onClick = { type.value = "transfer" },
                    tone = if (type.value == "transfer") ChipTone.Warn else ChipTone.Neutral,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(t.space2))

            ListItemRow(
                title = "父分类",
                sub = if (isChildEdit) "子分类不可更改父级" else null,
                leadingContent = {},
                trailingContent = {
                    Text(
                        text = parentName,
                        style = t.fontMD.copy(color = p.textMid),
                    )
                },
                onClick = {
                    if (!isChildEdit) showParentMenu.value = !showParentMenu.value
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (showParentMenu.value && !isChildEdit) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    ListItemRow(
                        title = "顶级",
                        sub = null,
                        leadingContent = {},
                        trailingContent = {
                            if (parentId.value == 0L) {
                                Text(text = "已选", style = t.fontXS.copy(color = p.accent))
                            }
                        },
                        onClick = {
                            parentId.value = 0L
                            showParentMenu.value = false
                        },
                    )
                    parentOptions.forEach { option ->
                        ListItemRow(
                            title = option.name,
                            sub = null,
                            leadingContent = {},
                            trailingContent = {
                                if (parentId.value == option.id) {
                                    Text(text = "已选", style = t.fontXS.copy(color = p.accent))
                                }
                            },
                            onClick = {
                                parentId.value = option.id
                                showParentMenu.value = false
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(t.space2))

            GlassField(
                value = budgetYuan.value,
                onValueChange = { budgetYuan.value = it.filter { c -> c.isDigit() || c == '.' } },
                placeholder = "月度预算（元）",
                keyboardType = KeyboardType.Decimal,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(t.space3))

            PrimaryButton(
                text = "保存",
                enabled = name.value.isNotBlank(),
                fullWidth = true,
                onClick = {
                    scope.launch {
                        if (name.value.isBlank()) return@launch
                        val cat = editingCategory.value
                        val input = FinCategoryInput(
                            name = name.value.trim(),
                            type = type.value,
                            parentId = parentId.value,
                            icon = cat?.icon ?: "",
                            sort = cat?.sort ?: 0,
                            monthlyBudget = yuanToFen(budgetYuan.value),
                            moduleFinance = cat?.moduleFinance,
                            moduleInventory = cat?.moduleInventory,
                            modulePlan = cat?.modulePlan,
                        )
                        if (cat == null) {
                            api.createCategory(input)
                        } else {
                            api.updateCategory(cat.id, input)
                        }
                        showSheet.value = false
                        load()
                    }
                },
            )
            SecondaryButton(
                text = "取消",
                fullWidth = true,
                onClick = { showSheet.value = false },
            )
        }
    }

    deleteTarget.value?.let { target ->
        GlassCard(modifier = Modifier.fillMaxWidth().padding(t.space3)) {
            Text(
                text = "删除分类",
                style = t.fontLG.copy(color = p.textHi),
            )
            Spacer(Modifier.height(t.space1))
            Text(
                text = "删除后不可恢复，确认删除分类 ${target.name}？",
                style = t.fontMD.copy(color = p.textMid),
            )
            Spacer(Modifier.height(t.space2))
            Row(horizontalArrangement = Arrangement.End) {
                SecondaryButton(
                    text = "取消",
                    onClick = { deleteTarget.value = null },
                )
                Spacer(Modifier.width(t.space1))
                PrimaryButton(
                    text = "删除",
                    onClick = {
                        deleteTarget.value = null
                        scope.launch {
                            api.deleteCategory(target.id)
                            load()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun CategoryCard(
    category: FinCategory,
    onEdit: (FinCategory) -> Unit,
    onDelete: (FinCategory) -> Unit,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    GlassCard(modifier = Modifier.fillMaxWidth().padding(vertical = t.space0)) {
        ListItemRow(
            title = category.name,
            sub = typeLabel(category.type),
            leadingContent = {
                Icon(
                    imageVector = typeIcon(category.type),
                    contentDescription = null,
                    tint = p.accent,
                    modifier = Modifier.size(t.iconSize),
                )
            },
            trailingContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                    IconButtonSlot(
                        icon = Icons.Filled.Edit,
                        contentDescription = "编辑",
                        onClick = { onEdit(category) },
                    )
                    IconButtonSlot(
                        icon = Icons.Filled.Delete,
                        contentDescription = "删除",
                        onClick = { onDelete(category) },
                    )
                }
            },
            onClick = { onEdit(category) },
        )
        category.children?.forEach { child ->
            ListItemRow(
                title = child.name,
                sub = typeLabel(child.type),
                leadingContent = {
                    Icon(
                        imageVector = typeIcon(child.type),
                        contentDescription = null,
                        tint = p.textLow,
                        modifier = Modifier.size(t.iconSize),
                    )
                },
                trailingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(t.space1)) {
                        IconButtonSlot(
                            icon = Icons.Filled.Edit,
                            contentDescription = "编辑",
                            onClick = { onEdit(child) },
                        )
                        IconButtonSlot(
                            icon = Icons.Filled.Delete,
                            contentDescription = "删除",
                            onClick = { onDelete(child) },
                        )
                    }
                },
                onClick = { onEdit(child) },
                modifier = Modifier.padding(start = t.space3),
            )
        }
    }
}

private fun typeLabel(type: String): String = when (type) {
    "expense" -> "支出"
    "income" -> "收入"
    "transfer" -> "转账"
    else -> type
}

private fun typeIcon(type: String): ImageVector = Icons.Filled.Star

private fun formatFenToYuan(fen: Long): String {
    if (fen == 0L) return ""
    val yuan = fen / 100
    val cent = fen % 100
    return if (cent == 0L) yuan.toString() else "$yuan.${cent.toString().padStart(2, '0')}"
}