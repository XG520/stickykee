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
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Scaffold
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import cn.stickykee.nativeapp.ui.components.GlassTopBar
import cn.stickykee.nativeapp.ui.components.IconButtonSlot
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
    onSettingsClick: () -> Unit,
    onBack: () -> Unit = {},
) {
    val p = LocalPalette.current
    val t = DesignTokens

    // 定义功能入口数据（财务模块需管理员授权：无查看权限时整项隐藏）
    val entries = buildList {
        if (financeVisible) add(LifeEntry(Icons.Outlined.AccountBalanceWallet, "财务", onFinanceClick))
        add(LifeEntry(Icons.Outlined.Inventory2, "库存", onStockClick))
        add(LifeEntry(Icons.Outlined.ShoppingCart, "购物清单", onShoppingClick))
        add(LifeEntry(Icons.Outlined.Map, "地图", onMapClick))
        add(LifeEntry(Icons.Outlined.Dashboard, "仪表盘", onHomeCanvasClick))
        add(LifeEntry(Icons.Outlined.ViewInAr, "户型图", onFloorplanClick))
        add(LifeEntry(Icons.Outlined.SmartToy, "自动化", onAutomationClick))
        add(LifeEntry(Icons.Outlined.Settings, "设置", onSettingsClick))
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = "生活",
                navigationContent = {
                    IconButtonSlot(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回桌面",
                        onClick = onBack,
                    )
                },
            )
        },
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
