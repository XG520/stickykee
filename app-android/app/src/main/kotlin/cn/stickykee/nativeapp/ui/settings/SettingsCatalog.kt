package cn.stickykee.nativeapp.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 设置项路由 id：主页每行的唯一标识，二级页据此分发。
 * 用字符串而非多个 Detail 变体，避免路由爆炸；ShellScreen 只增加一个带 id 的 Detail。
 */
object SettingIds {
    const val ACCOUNT = "account"
    const val USERS = "users"
    const val DEVICES = "devices"
    const val KEYS = "keys"
    const val SERVER = "server"
    const val CONNECTION = "connection"
    const val SYNC = "sync"
    const val APPEARANCE = "appearance"
    const val LAYOUT = "layout"
    const val THEME_STORE = "theme_store"
    const val PLUGIN_CENTER = "plugin_center"
    const val WEATHER_THEME = "weather_theme"
    const val MI_BAND = "mi_band"
    const val AUTO_FINANCE = "auto_finance"
    const val NOTIFY = "notify"
    const val WECHAT_PUSH = "wechat_push"
    const val NOTIFY_CHANNELS = "notify_channels"
    const val ASSISTANT = "assistant"
    const val ABOUT = "about"
}

/**
 * 彩色图标：语义色 + filled 图标。小米系统设置的图标色是固定品牌色（不跟随主题强调色），
 * 这里用一组饱和中间调，深浅主题下配白色图标都清晰。
 */
data class SettingGlyph(val color: Color, val icon: ImageVector)

/** 一级页的一条设置项入口 */
data class SettingEntry(
    val id: String,
    val title: String,
    val sub: String? = null,
    val value: String? = null,
    val glyph: SettingGlyph,
    val keywords: String = "",
)

/** 一级页的一个分组卡片 */
data class SettingGroup(val title: String, val entries: List<SettingEntry>)

private val GlyphAccount = SettingGlyph(Color(0xFFE8915C), Icons.Filled.Person)
private val GlyphUsers = SettingGlyph(Color(0xFF5CA8E8), Icons.Filled.Group)
private val GlyphDevices = SettingGlyph(Color(0xFF4B82E0), Icons.Filled.Devices)
private val GlyphKeys = SettingGlyph(Color(0xFFC8A03E), Icons.Filled.VpnKey)
private val GlyphServer = SettingGlyph(Color(0xFF9C82E8), Icons.Filled.Storage)
private val GlyphConnection = SettingGlyph(Color(0xFF3FA37A), Icons.Rounded.Wifi)
private val GlyphSync = SettingGlyph(Color(0xFF2FA6AC), Icons.Filled.Sync)
private val GlyphAppearance = SettingGlyph(Color(0xFFE0739C), Icons.Filled.Palette)
private val GlyphLayout = SettingGlyph(Color(0xFF5B7FE8), Icons.Filled.GridView)
private val GlyphThemeStore = SettingGlyph(Color(0xFFB56BC2), Icons.Filled.Storefront)
private val GlyphPluginCenter = SettingGlyph(Color(0xFF5EC4B0), Icons.Filled.Extension)
private val GlyphWeatherTheme = SettingGlyph(Color(0xFF4C9FE8), Icons.Filled.WbCloudy)
private val GlyphMiBand = SettingGlyph(Color(0xFF3FA37A), Icons.Filled.Watch)
private val GlyphAuto = SettingGlyph(Color(0xFFE07A50), Icons.Filled.ReceiptLong)
private val GlyphNotify = SettingGlyph(Color(0xFFE05C5C), Icons.Filled.Notifications)
private val GlyphWechat = SettingGlyph(Color(0xFF3DBE7B), Icons.Filled.Chat)
private val GlyphNotifyChannels = SettingGlyph(Color(0xFFE05C8A), Icons.Filled.Notifications)
private val GlyphAssistant = SettingGlyph(Color(0xFF7C83F6), Icons.Filled.SmartToy)
private val GlyphAbout = SettingGlyph(Color(0xFF78899E), Icons.Filled.Info)

/**
 * 构建主页分组。右侧 value 由调用方传入实时状态（服务器地址/连接状态/同步状态等），
 * 保证列表里的摘要与二级页详情一致。
 */
fun settingGroups(
    accountValue: String,
    devicesValue: String,
    keysValue: String,
    serverValue: String,
    connectionValue: String,
    syncValue: String,
    appearanceValue: String,
    layoutValue: String,
    themeStoreValue: String,
    /** 插件中心摘要（已安装数量），留空时只显示副标题 */
    pluginCenterValue: String = "",
    autoValue: String,
    notifyValue: String,
    weatherThemeValue: String = "",
    miBandValue: String = "",
    assistantValue: String = "",
    aboutValue: String = "",
    wechatValue: String = "",
    /** 通知渠道摘要（已启用数量） */
    notifyChannelsValue: String = "",
    /** 用户管理仅管理员可见（对齐 Web 端 auth.isAdmin 标签门控） */
    showUsers: Boolean = false,
    /** 微信通知是系统级配置，仅管理员可见（Web 端同样按 auth.isAdmin 门控） */
    showWechat: Boolean = false,
    /** 通知渠道同为系统级配置，仅管理员可见 */
    showNotifyChannels: Boolean = false,
): List<SettingGroup> = listOf(
    SettingGroup("账号与设备", listOf(
        SettingEntry(
            SettingIds.ACCOUNT, "账号", sub = "个人信息与权限",
            value = accountValue, glyph = GlyphAccount, keywords = "用户名 管理员 权限 密码 account",
        ),
        SettingEntry(
            SettingIds.USERS, "用户管理", sub = "新建 · 权限 · 改密",
            value = if (showUsers) "管理员" else "",
            glyph = GlyphUsers, keywords = "用户 管理 新建 权限 管理员 users",
        ),
        SettingEntry(
            SettingIds.DEVICES, "我的设备", value = devicesValue,
            glyph = GlyphDevices, keywords = "HA 实例 设备 别名 devices",
        ),
        SettingEntry(
            SettingIds.KEYS, "接口与密钥", sub = "HA Token · AI · 条码库",
            value = keysValue, glyph = GlyphKeys, keywords = "token 密钥 HA AI 条码 高德 keys",
        ),
    )).let { SettingGroup(it.title, it.entries.filter { e -> e.id != SettingIds.USERS || showUsers }) },
    SettingGroup("连接与同步", listOf(
        SettingEntry(
            SettingIds.SERVER, "服务器", value = serverValue,
            glyph = GlyphServer, keywords = "地址 服务器 server",
        ),
        SettingEntry(
            SettingIds.CONNECTION, "实时连接", value = connectionValue,
            glyph = GlyphConnection, keywords = "WS websocket 连接 状态",
        ),
        SettingEntry(
            SettingIds.SYNC, "布局同步", value = syncValue,
            glyph = GlyphSync, keywords = "同步 上传 下载 云端 冲突",
        ),
    )),
    SettingGroup("个性化", listOf(
        SettingEntry(
            SettingIds.APPEARANCE, "外观主题", value = appearanceValue,
            glyph = GlyphAppearance, keywords = "浅色 深色 强调色 主题 模式",
        ),
        SettingEntry(
            SettingIds.LAYOUT, "桌面排版", value = layoutValue,
            glyph = GlyphLayout, keywords = "网格 4x6 5x9 排版 列 行",
        ),
        SettingEntry(
            SettingIds.THEME_STORE, "主题与卡片", value = themeStoreValue,
            glyph = GlyphThemeStore, keywords = "主题包 卡片包 集成 自定义 导入 商店",
        ),
        SettingEntry(
            SettingIds.PLUGIN_CENTER, "插件中心", sub = "主题 · 卡片 · 功能",
            value = pluginCenterValue,
            glyph = GlyphPluginCenter, keywords = "插件 plugin 扩展 zip 导入 安装 主题 卡片 功能 动作",
        ),
        SettingEntry(
            SettingIds.WEATHER_THEME, "天气主题", sub = "16 种天气 · 四季节气",
            value = weatherThemeValue,
            glyph = GlyphWeatherTheme, keywords = "天气 主题 动态背景 雨 雪 雷暴 时钟",
        ),
        SettingEntry(
            SettingIds.MI_BAND, "手环连接", sub = "auth key · 蓝牙 · 配对连接",
            value = miBandValue,
            glyph = GlyphMiBand, keywords = "小米手环 手环 蓝牙 配对连接 auth key",
        ),
    )),
    SettingGroup("应用", buildList {
        add(
            SettingEntry(
                SettingIds.AUTO_FINANCE, "自动记账", value = autoValue,
                glyph = GlyphAuto, keywords = "支付通知 微信 支付宝 记账",
            ),
        )
        add(
            SettingEntry(
                SettingIds.NOTIFY, "通知与提醒", sub = "提醒类型 · 免打扰 · 铃声",
                value = notifyValue, glyph = GlyphNotify, keywords = "通知 免打扰 铃声 提醒 权限",
            ),
        )
        // 微信测试号模板消息推送：系统级配置，仅管理员可见
        if (showWechat) {
            add(
                SettingEntry(
                    SettingIds.WECHAT_PUSH, "微信通知", sub = "测试号模板消息 · 告警推送",
                    value = wechatValue, glyph = GlyphWechat,
                    keywords = "微信 推送 模板消息 wechat push 测试号 公众号",
                ),
            )
        }
        // 统一通知渠道：HA 通知转发到微信/企业微信/钉钉/QQ/邮件，系统级配置仅管理员可见
        if (showNotifyChannels) {
            add(
                SettingEntry(
                    SettingIds.NOTIFY_CHANNELS, "通知渠道", sub = "HA 通知转发 · 渠道开关 · 测试",
                    value = notifyChannelsValue, glyph = GlyphNotifyChannels,
                    keywords = "通知 渠道 企业微信 钉钉 QQ 邮件 微信 HA 转发 notify",
                ),
            )
        }
        add(
            SettingEntry(
                SettingIds.ASSISTANT, "助手与 TTS", sub = "智能体 · 朗读 · 助手形象",
                value = assistantValue, glyph = GlyphAssistant,
                keywords = "assistant agent 智能体 tts 语音 朗读 音色 头像",
            ),
        )
        add(
            SettingEntry(
                SettingIds.ABOUT, "关于", value = aboutValue,
                glyph = GlyphAbout, keywords = "版本 包名 关于 更新",
            ),
        )
    }),
)

/**
 * 搜索过滤：命中标题 / 副标题 / 状态 / 关键词（大小写不敏感），空查询返回全部分组。
 * 过滤后丢弃空分组，空结果由界面显示空态。
 */
fun filterGroups(groups: List<SettingGroup>, query: String): List<SettingGroup> {
    val q = query.trim()
    if (q.isEmpty()) return groups
    return groups.mapNotNull { group ->
        val hits = group.entries.filter { entry ->
            listOfNotNull(entry.title, entry.sub, entry.value, entry.keywords)
                .any { it.contains(q, ignoreCase = true) }
        }
        if (hits.isEmpty()) null else group.copy(entries = hits)
    }
}

/** 二级页标题：与主页行标题一致 */
fun sectionTitle(id: String): String = when (id) {
    SettingIds.ACCOUNT -> "账号"
    SettingIds.USERS -> "用户管理"
    SettingIds.DEVICES -> "我的设备"
    SettingIds.KEYS -> "接口与密钥"
    SettingIds.SERVER -> "服务器"
    SettingIds.CONNECTION -> "实时连接"
    SettingIds.SYNC -> "布局同步"
    SettingIds.APPEARANCE -> "外观主题"
    SettingIds.LAYOUT -> "桌面排版"
    SettingIds.THEME_STORE -> "主题与卡片"
    SettingIds.PLUGIN_CENTER -> "插件中心"
    SettingIds.WEATHER_THEME -> "天气主题"
    SettingIds.MI_BAND -> "小米手环直连"
    SettingIds.AUTO_FINANCE -> "自动记账"
    SettingIds.NOTIFY -> "通知与提醒"
    SettingIds.WECHAT_PUSH -> "微信通知"
    SettingIds.NOTIFY_CHANNELS -> "通知渠道"
    SettingIds.ASSISTANT -> "助手与 TTS"
    SettingIds.ABOUT -> "关于"
    else -> "设置"
}
