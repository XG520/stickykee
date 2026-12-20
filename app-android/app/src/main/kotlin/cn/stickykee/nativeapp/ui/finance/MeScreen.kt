package cn.stickykee.nativeapp.ui.finance

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Cottage
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Wallet
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.common.api.FinanceApi
import cn.stickykee.nativeapp.common.model.FinAccount
import cn.stickykee.nativeapp.common.model.FinStats
import cn.stickykee.nativeapp.ui.components.Chip
import cn.stickykee.nativeapp.ui.components.ChipTone
import cn.stickykee.nativeapp.ui.components.GlassCard
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
import cn.stickykee.nativeapp.ui.components.ListItemRow
import cn.stickykee.nativeapp.ui.life.currentMonth
import cn.stickykee.nativeapp.ui.life.formatMoney
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.nio.charset.Charset

/**
 * 我的（对齐 Web FinanceMeView）：总资产 + 账户列表 + 功能入口（账户/分类/周期账单/报表/
 * 导入账单/导出本月 CSV/自动记账/返回生活）。
 */
@Composable
fun MeScreen(
    api: FinanceApi,
    onAccounts: () -> Unit,
    onCategories: () -> Unit,
    onRecurring: () -> Unit,
    onReports: () -> Unit,
    onAuto: () -> Unit,
    onCalc: () -> Unit,
    onBackToLife: () -> Unit,
    onBack: () -> Unit,
    showBack: Boolean = true,
) {
    val p = LocalPalette.current
    val t = DesignTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val month = remember { currentMonth() }

    var stats by remember { mutableStateOf<FinStats?>(null) }
    var accounts by remember { mutableStateOf<List<FinAccount>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        error = ""
        try {
            stats = api.stats(month)
            accounts = api.listAccounts(all = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    // CSV 导入：选文件 → 交服务端解析并写入（按交易单号去重）
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            message = ""
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.decodeBill()
                }
                if (text.isNullOrBlank()) {
                    message = "读取文件失败"
                } else {
                    val target = accounts.firstOrNull { !it.archived }?.id ?: 0L
                    val res = api.importBill(text, target, commit = true)
                    val obj = res as? JsonObject
                    fun num(key: String): Int = (obj?.get(key) as? JsonPrimitive)?.intOrNull ?: 0
                    message = "导入完成：共 ${num("total")} 条，写入 ${num("imported")} 条，" +
                        "重复 ${num("duplicates")} 条，跳过 ${num("skipped")} 条"
                    load()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "导入失败"
            } finally {
                busy = false
            }
        }
    }

    val activeAccounts = accounts.filter { !it.archived }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = if (showBack) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            GlassTopBar(
                title = "我的",
                topAligned = !showBack,
                statusBarPadding = showBack, // 嵌在账本外壳时外层已让位；作为独立二级页时顶栏自己让位
                navigationContent = {
                    if (showBack) {
                        IconButtonSlot(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            onClick = onBack,
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space2),
        ) {
            // 资产总览
            item {
                val totalBalance = stats?.balance ?: 0L
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("总资产", style = t.fontXS.copy(color = p.textMid))
                    Spacer(Modifier.height(t.space0))
                    Text(
                        text = formatMoney(totalBalance),
                        style = t.fontXL.copy(
                            fontSize = 30.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = t.moneyFont,
                        ),
                        color = if (totalBalance < 0L) p.err else p.textHi,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(t.space1))
                    Text(
                        text = if (loading) "加载中…" else "${activeAccounts.size} 个在用账户",
                        style = t.fontXS.copy(color = p.textMid),
                    )
                }
            }

            if (error.isNotEmpty()) {
                item { Text(text = error, style = t.fontXS.copy(color = p.err)) }
            }
            if (message.isNotEmpty()) {
                item { Text(text = message, style = t.fontXS.copy(color = p.textMid)) }
            }

            // 账户列表
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("账户", style = t.fontMD.copy(color = p.textHi), modifier = Modifier.weight(1f))
                        Chip(text = "管理", selected = false, tone = ChipTone.Accent, onClick = onAccounts)
                    }
                    Spacer(Modifier.height(t.space1))
                    if (accounts.isEmpty()) {
                        Text(
                            text = "还没有账户",
                            style = t.fontXS.copy(color = p.textMid),
                            modifier = Modifier.padding(vertical = t.space1),
                        )
                    } else {
                        accounts.forEach { acc ->
                            AccountRow(account = acc)
                        }
                    }
                }
            }

            // 功能入口
            item {
                GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        EntryRow(Icons.Outlined.AccountBalanceWallet, "账户管理", onAccounts)
                        EntryRow(Icons.Outlined.Category, "分类管理", onCategories)
                        EntryRow(Icons.AutoMirrored.Outlined.ReceiptLong, "周期账单", onRecurring)
                        EntryRow(Icons.Outlined.Bookmarks, "已保存报表", onReports)
                        EntryRow(
                            icon = Icons.Outlined.UploadFile,
                            title = if (busy) "导入中…" else "导入账单",
                            onClick = {
                                if (!busy) importLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                            },
                        )
                        EntryRow(
                            icon = Icons.Outlined.Download,
                            title = "导出本月 CSV",
                            onClick = {
                                if (busy) return@EntryRow
                                scope.launch {
                                    busy = true
                                    message = ""
                                    try {
                                        val export = api.exportCsv(month)
                                        val name = export.filename.ifBlank { "finance-$month.csv" }
                                        val saved = withContext(Dispatchers.IO) { saveCsv(context, name, export.content) }
                                        message = if (saved.isBlank()) "导出失败：无法写入文件" else "已导出：$saved"
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        message = e.message ?: "导出失败"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        )
                        EntryRow(Icons.Outlined.NotificationsActive, "自动记账", onAuto)
                        EntryRow(Icons.Outlined.Calculate, "消费计算器", onCalc)
                        EntryRow(Icons.Outlined.Cottage, "返回生活", onBackToLife, drawDivider = false)
                    }
                }
            }
        }
    }
}

/** 账户行：类型图标 + 名称/类型 + 余额。 */
@Composable
private fun AccountRow(account: FinAccount) {
    val p = LocalPalette.current
    val t = DesignTokens
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = t.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(36.dp).background(p.bgGlass2, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = accountIcon(account.kind),
                contentDescription = null,
                tint = p.textMid,
                modifier = Modifier.size(t.iconSizeSm),
            )
        }
        Spacer(Modifier.width(t.space2))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = account.name,
                    style = t.fontSM.copy(color = p.textHi),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (account.archived) {
                    Spacer(Modifier.width(t.space0))
                    Text("已归档", style = t.fontXS.copy(fontSize = 10.sp, color = p.textLow))
                }
            }
            Text(
                text = accountKindLabel(account.kind),
                style = t.fontXS.copy(fontSize = 10.sp, color = p.textMid),
            )
        }
        Text(
            text = formatMoney(account.balance),
            style = t.fontSM.copy(fontFamily = t.moneyFont),
            color = if (account.balance < 0L) p.err else p.textHi,
        )
    }
}

/** 功能入口行（与设置页/列表页同一行口径）。 */
@Composable
private fun EntryRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    drawDivider: Boolean = true,
) {
    val p = LocalPalette.current
    ListItemRow(
        title = title,
        onClick = onClick,
        drawDivider = drawDivider,
        modifier = Modifier.fillMaxWidth(),
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = p.rowIcon,
                modifier = Modifier.size(DesignTokens.iconSizeSm),
            )
        },
        trailingContent = {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.textLow,
                modifier = Modifier.size(20.dp),
            )
        },
    )
}

private fun accountIcon(kind: String): ImageVector = when (kind) {
    "cash" -> Icons.Outlined.Payments
    "debit" -> Icons.Outlined.AccountBalance
    "credit" -> Icons.Outlined.CreditCard
    "alipay" -> Icons.Outlined.QrCode
    "wechat" -> Icons.Outlined.Chat
    else -> Icons.Outlined.Wallet
}

private fun accountKindLabel(kind: String): String = when (kind) {
    "cash" -> "现金"
    "debit" -> "储蓄卡"
    "credit" -> "信用卡"
    "alipay" -> "支付宝"
    "wechat" -> "微信"
    "ewallet" -> "电子钱包"
    "savings" -> "储蓄"
    else -> "其他"
}

/** 账单字节解码：UTF-8 优先，出现替换字符时按 GBK（微信/支付宝导出常见）兜底。 */
private fun ByteArray.decodeBill(): String {
    val utf8 = toString(Charsets.UTF_8)
    if (!utf8.contains('\uFFFD')) return utf8
    return runCatching { toString(Charset.forName("GBK")) }.getOrDefault(utf8)
}

/**
 * 写 CSV 到下载目录（API 29+ 走 MediaStore，低版本落到应用外部目录），返回可展示的保存位置。
 * 失败返回空串。
 */
private fun saveCsv(context: Context, name: String, content: String): String = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return ""
        resolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) } ?: return ""
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        "下载/$name"
    } else {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(dir, name)
        file.writeText(content)
        file.absolutePath
    }
}.getOrDefault("")
