package cn.stickykee.nativeapp.ui.nav

import cn.stickykee.nativeapp.common.model.FinTransaction

/** 根路由：首启配置 / 登录 / 已登录外壳。 */
sealed class Dest(val route: String) {
    data object ServerConfig : Dest("server_config")
    data object Login : Dest("login")
    data object Shell : Dest("shell")
}

/** 底部导航（对齐 APK 端 6 项：首页/空间/设备·场景/消息/生活/设置）。 */
enum class Tab(val label: String) {
    Home("首页"),
    Space("空间"),
    Devices("设备·场景"),
    Messages("消息"),
    Life("生活"),
    Settings("设置"),
}

/** 外壳内的详情页（覆盖在底栏之上，系统返回键退栈）。 */
sealed interface Detail {
    data object Map : Detail
    /** 足迹 / 轨迹回放独立窗口：从地图页进入，自带 MapView 与播放条 */
    data object TrackReplay : Detail
    data object Devices : Detail
    /** HA 持久通知列表：persistent_notification 合成实体，支持单条/全部关闭 */
    data object Notifications : Detail
    data object Conversations : Detail
    data object Life : Detail
    data object Settings : Detail
    /** 设置二级页：按 id 分发到账号/设备/服务器/同步/外观/排版/关于等详情页 */
    data class SettingsSection(val id: String) : Detail
    /** 主题商店：分类 / 热门 / 检索 / 预览 / 一键应用 / 自定义主题 / 主题包导入 */
    data object ThemeStore : Detail
    /** 插件中心：主题 / 卡片 / 功能三类插件 zip 导入安装、启停、配置与声明式功能页 */
    data object PluginCenter : Detail
    /** 主题定制：纯原生细粒度美化（字体/字重/图标/单图标字形/动效/背景/形状密度），实时预览 */
    data object ThemeStudio : Detail
    /** 天气主题：7 种天气 × 6 个时段动态主题，可设为全局动态背景 */
    data object WeatherTheme : Detail
    /** 手环连接设置：填 auth key、扫描并连接设备；数据/表盘/运动管理另见 [MiBandManage] */
    data object MiBand : Detail
    /** 手环管理：设备概览、健康数据、表盘、运动与日志 */
    data object MiBandManage : Detail
    data object Transactions : Detail
    data object AddTransaction : Detail
    /** 明细里「编辑这笔」：带着这笔账目进入记一笔表单（预填 + PUT 保存） */
    data class EditTransaction(val tx: FinTransaction) : Detail
    data object FinanceReports : Detail
    /** 图表：任意区间聚合 + 双线趋势 + 分类占比 + 明细弹层 */
    data object FinanceCharts : Detail
    /** 消费计算器：连续加减表达式实时合计 + 本地历史 */
    data object FinanceCalc : Detail
    /** 计划：月度预算进度 + 周期账单管理 */
    data object FinancePlan : Detail
    /** 我的：总资产 / 账户 / 导入导出等功能入口 */
    data object FinanceMe : Detail
    data object FinanceBudget : Detail
    data object FinanceAccounts : Detail
    data object FinanceCategories : Detail
    data object FinanceRecurring : Detail
    data object FinanceAuto : Detail
    /** 账本主外壳：底部 5 位栏（明细/图表/记一笔/计划/我的），对齐原套壳 /inventory/finance */
    data object FinanceShell : Detail
    /** 库存页：action 支持「扫码入库」(scan) 与「盘点」(stocktake) 的快捷入口直达。 */
    data class Stock(val action: String = "") : Detail
    /** 购物清单页：openAdd=true 时进入即打开新增弹层（对齐「加购物项」快捷操作）。 */
    data class Shopping(val openAdd: Boolean = false) : Detail
    data object Floorplan : Detail
    /** 户型图编辑：原生页只读展示，编辑仍走 Web（`/apk/floorplan?edit=1`）。 */
    data object FloorplanEditor : Detail
    data object AutomationEditor : Detail
    /** 数据分析：HA 传感器趋势折线 + 股票/基金/黄金 K 线分析，可配置实体或回退模拟数据 */
    data object DataMining : Detail
    /** 实盘看盘分区详情：pane 取 overview/analysis/trades/holdings 的 key，概览页点入口进入 */
    data class GoldWatch(val pane: String) : Detail
    /** 创作中心：手机端发布京东创作者中心文章/动态/视频，支持 AI 润色与生成 */
    data object CreatorCenter : Detail
    /** 原生日程：读写账号级 schedules 偏好，联动节假日传感器 */
    data object Schedule : Detail
    data class Chat(val user: String) : Detail
}
