package cn.stickykee.nativeapp.ui.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.Redeem
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.model.FinCategory
import cn.stickykee.nativeapp.ui.design.Sk
import cn.stickykee.nativeapp.ui.design.SkIconBadge
import cn.stickykee.nativeapp.ui.design.SkSheet
import cn.stickykee.nativeapp.ui.design.SkType
import cn.stickykee.nativeapp.ui.design.skPressable
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import cn.stickykee.nativeapp.ui.theme.Palette

/**
 * 一套分类，三个功能共用。
 *
 * 服务端只有 `module_finance / module_inventory / module_plan` 三个开关，
 * 购物清单取的是库存分类（购物清单项最终落到库存物品上），所以这里把
 * 「库存」和「购物清单」合并成一个徽标展示，避免出现两个永远同开同关的开关。
 */
enum class SkCatModule(val label: String) {
    FINANCE("记账"),
    INVENTORY("库存·购物"),
    PLAN("计划"),
}

/** 该分类当前被哪些功能启用 */
fun FinCategory.catModules(): List<SkCatModule> = buildList {
    if (moduleFinance) add(SkCatModule.FINANCE)
    if (moduleInventory) add(SkCatModule.INVENTORY)
    if (modulePlan) add(SkCatModule.PLAN)
}

fun SkCatModule.tone(p: Palette): Color = when (this) {
    SkCatModule.FINANCE -> p.info
    SkCatModule.INVENTORY -> p.ok
    SkCatModule.PLAN -> p.warn
}

/**
 * 记账页可选分类。
 *
 * 只显示启用了「记账」的分类；如果一条都没启用（老数据或用户全关了），
 * 退回显示全部同类分类并标记 fallback，保证用户永远能记上账。
 */
data class FinanceCategoryPick(
    val tops: List<FinCategory>,
    val fellBack: Boolean,
)

fun financePick(tree: List<FinCategory>, type: String): FinanceCategoryPick {
    val sameType = tree.filter { it.type == type && it.parentId == 0L }
    val enabled = sameType.filter { it.moduleFinance }
    val chosen = if (enabled.isNotEmpty()) enabled else sameType
    return FinanceCategoryPick(
        tops = chosen.sortedWith(compareByDescending<FinCategory> { it.usage }.thenBy { it.sort }.thenBy { it.id }),
        fellBack = enabled.isEmpty() && sameType.isNotEmpty(),
    )
}

/** 分类在记账里被使用过多少次（服务端统计，用于把常用分类排到前面） */
fun FinCategory.usageLabel(): String = if (usage > 0) "$usage 次" else "未使用"

/** 模块徽标：一行小胶囊，直接看出这条分类属于哪些功能 */
@Composable
fun CatModuleBadges(
    category: FinCategory,
    modifier: Modifier = Modifier,
    onToggle: ((SkCatModule) -> Unit)? = null,
) {
    val p = LocalPalette.current
    val mods = category.catModules()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mods.isEmpty()) {
            Text("未启用", style = SkType.label.copy(fontSize = 10.sp), color = p.textLow)
            return@Row
        }
        mods.forEach { m ->
            val tone = m.tone(p)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(tone.copy(alpha = 0.16f))
                    .then(
                        if (onToggle != null) {
                            Modifier.skPressable(scaleTo = 0.92f) { onToggle(m) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = m.label,
                    style = SkType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    color = tone,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 子分类选择弹层（记账页用）。
 *
 * 原来是点父级后在网格里插入一条"子分类"面板，卡片被顶下去很容易点错；
 * 改成底部弹层：父级本身 + 子分类排成一列，附带使用次数，点一下即选中。
 */
@Composable
fun CategoryChildrenSheet(
    parent: FinCategory,
    selectedId: Long,
    onSelect: (FinCategory) -> Unit,
    onDismiss: () -> Unit,
    onManage: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val children = parent.children.orEmpty()
    SkSheet(
        title = parent.name,
        subtitle = "选一个子分类，或直接用「${parent.name}」",
        onDismiss = onDismiss,
        footer = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onManage != null) {
                    Text(
                        text = "编辑分类",
                        style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                        color = p.accentInk,
                        modifier = Modifier
                            .clip(CircleShape)
                            .skPressable(scaleTo = 0.94f, onClick = onManage)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "关闭",
                    style = SkType.sub.copy(fontWeight = FontWeight.Medium),
                    color = p.textMid,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Sk.surfaceHigh())
                        .skPressable(scaleTo = 0.94f, onClick = onDismiss)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CategoryPickRow(
                title = "直接用「${parent.name}」",
                category = parent,
                selected = selectedId == parent.id,
                onClick = { onSelect(parent) },
            )
            if (children.isNotEmpty()) {
                Spacer(Modifier.size(2.dp))
                Text("子分类", style = SkType.label, color = p.textLow)
                children.forEach { child ->
                    CategoryPickRow(
                        title = child.name,
                        category = child,
                        selected = selectedId == child.id,
                        onClick = { onSelect(child) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryPickRow(
    title: String,
    category: FinCategory,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) p.accent.copy(alpha = 0.14f) else Sk.surfaceHigh())
            .skPressable(scaleTo = 0.985f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkIconBadge(
            icon = skCategoryIcon(category.icon),
            tone = if (selected) p.accent else p.textMid,
            size = 34.dp,
            glyphSize = 18.dp,
            solid = selected,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = SkType.rowTitle,
                color = p.textHi,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.size(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CatModuleBadges(category)
                if (category.usage > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text("${category.usage} 笔", style = SkType.label, color = p.textLow)
                }
            }
        }
        if (selected) {
            Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = p.accent)
        }
    }
}

/** 分类图标字形：Material 图标名 → 内置矢量（与记账页网格同一套，保证三个功能看到一致） */
fun skCategoryIcon(name: String): ImageVector = when (name) {
    "restaurant", "food", "lunch", "dinner", "table_restaurant", "nutrition" -> Icons.Outlined.Restaurant
    "local_grocery_store", "grocery", "食品", "食品饮料" -> Icons.Outlined.LocalGroceryStore
    "directions_bus", "bus", "交通" -> Icons.Outlined.DirectionsBus
    "directions_car", "car", "taxi", "two_wheeler" -> Icons.Outlined.DirectionsCar
    "shopping_bag", "shopping_cart", "shopping", "store", "购物", "服饰" -> Icons.Outlined.ShoppingBag
    "home", "house", "cottage", "日用" -> Icons.Outlined.Home
    "apartment", "居住" -> Icons.Outlined.Apartment
    "phone_iphone", "phone", "通讯" -> Icons.Outlined.PhoneIphone
    "sports_esports", "娱乐" -> Icons.Outlined.SportsEsports
    "flight", "travel", "flight_takeoff", "旅游" -> Icons.Outlined.Flight
    "medical_services", "health_and_safety", "hospital", "local_hospital", "医疗", "药品保健" -> Icons.Outlined.LocalHospital
    "school", "education", "book", "教育" -> Icons.Outlined.School
    "fitness_center", "运动" -> Icons.Outlined.FitnessCenter
    "pets", "宠物" -> Icons.Outlined.Pets
    "redeem", "人情" -> Icons.Outlined.Redeem
    "payments", "cash", "wallet", "account_balance_wallet" -> Icons.Outlined.Payments
    "emoji_events", "奖金" -> Icons.Outlined.EmojiEvents
    "trending_up", "理财" -> Icons.AutoMirrored.Outlined.TrendingUp
    "work", "salary", "business", "briefcase", "兼职" -> Icons.Outlined.Work
    "card_giftcard", "红包" -> Icons.Outlined.CardGiftcard
    "more_horiz", "其他支出", "其他收入" -> Icons.Outlined.MoreHoriz
    "movie", "entertainment" -> Icons.Outlined.Movie
    "coffee", "local_cafe", "cake" -> Icons.Outlined.LocalCafe
    "check_circle" -> Icons.Outlined.CheckCircle
    else -> Icons.AutoMirrored.Outlined.Label
}

/** 分类类型的中文名（列表、徽标共用） */
fun categoryTypeLabel(type: String): String = when (type) {
    "expense" -> "支出"
    "income" -> "收入"
    "transfer" -> "转账"
    else -> type
}
