package cn.stickykee.nativeapp.ui.life

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LifeHomeScreen(
    financeVisible: Boolean = true,
    onFinanceClick: () -> Unit,
    onStockClick: () -> Unit,
    onShoppingClick: () -> Unit,
    onMapClick: () -> Unit,
    onHomeCanvasClick: () -> Unit,
    onFloorplanClick: () -> Unit,
    onAutomationClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    // 定义功能入口数据（财务模块需管理员授权：无查看权限时整项隐藏）
    val entries = buildList {
        if (financeVisible) add(LifeEntry(Icons.Filled.AccountBalanceWallet, "财务", onFinanceClick))
        add(LifeEntry(Icons.Filled.Inventory2, "库存", onStockClick))
        add(LifeEntry(Icons.Filled.ShoppingCart, "购物清单", onShoppingClick))
        add(LifeEntry(Icons.Filled.Map, "地图", onMapClick))
        add(LifeEntry(Icons.Filled.Dashboard, "仪表盘", onHomeCanvasClick))
        add(LifeEntry(Icons.Filled.ViewInAr, "户型图", onFloorplanClick))
        add(LifeEntry(Icons.Filled.SmartToy, "自动化", onAutomationClick))
        add(LifeEntry(Icons.Filled.Settings, "设置", onSettingsClick))
    }

    // 页面骨架与顶部栏
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("生活") })
        }
    ) { innerPadding ->
        // 三列网格展示入口卡片
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            items(entries) { entry ->
                LifeEntryCard(entry)
            }
        }
    }
}

private data class LifeEntry(
    val icon: ImageVector,
    val title: String,
    val onClick: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LifeEntryCard(entry: LifeEntry) {
    // 可点击卡片，自带水波纹
    Card(
        onClick = entry.onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        // 内容垂直居中
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 48dp 图标
            Icon(
                imageVector = entry.icon,
                contentDescription = entry.title,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            // 14sp 名称
            Text(
                text = entry.title,
                fontSize = 14.sp
            )
        }
    }
}