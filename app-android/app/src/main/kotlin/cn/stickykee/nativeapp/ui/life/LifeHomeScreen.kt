package cn.stickykee.nativeapp.ui.life

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.GridTile
import cn.stickykee.nativeapp.ui.theme.DesignTokens
import cn.stickykee.nativeapp.ui.theme.LocalPalette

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
    val p = LocalPalette.current
    val t = DesignTokens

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

    Scaffold(
        containerColor = Color.Transparent,
        topBar = { GlassTopBar(title = "生活") },
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(t.space3),
            horizontalArrangement = Arrangement.spacedBy(t.space3),
            verticalArrangement = Arrangement.spacedBy(t.space3),
        ) {
            items(entries) { entry ->
                GridTile(
                    icon = entry.icon,
                    title = entry.title,
                    onClick = entry.onClick,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private data class LifeEntry(
    val icon: ImageVector,
    val title: String,
    val onClick: () -> Unit
)
