package cn.stickykee.nativeapp.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置页目录的纯逻辑回归：搜索过滤、分组去重、id 唯一性。
 * 用手工构造的 SettingEntry（不依赖真实图标）隔离 UI，只验证过滤语义。
 */
class SettingsCatalogTest {

    private fun entry(id: String, title: String, sub: String? = null, value: String? = null, kw: String = "") =
        SettingEntry(
            id = id, title = title, sub = sub, value = value,
            glyph = SettingGlyph(Color.White, Icons.Filled.Search), keywords = kw,
        )

    private val groups = listOf(
        SettingGroup("账号与设备", listOf(
            entry("account", "账号", sub = "个人信息", value = "张三", kw = "用户名 权限"),
            entry("devices", "我的设备", value = "3 个实例", kw = "HA 实例"),
        )),
        SettingGroup("连接与同步", listOf(
            entry("server", "服务器", value = "http://a.com", kw = "地址 server"),
            entry("sync", "布局同步", value = "完成", kw = "上传 下载 云端"),
        )),
    )

    @Test
    fun emptyQuery_returnsAllGroups() {
        assertEquals(groups, filterGroups(groups, ""))
        assertEquals(groups, filterGroups(groups, "   "))
    }

    @Test
    fun queryMatchesTitleCaseInsensitively() {
        val r = filterGroups(groups, "账号")
        assertEquals(1, r.size)
        assertEquals("账号与设备", r[0].title)
        assertEquals(listOf("account"), r[0].entries.map { it.id })
        // 大小写不敏感（英文关键词）
        assertEquals(1, filterGroups(groups, "SERVER").size)
    }

    @Test
    fun queryMatchesSubValueAndKeywords() {
        // 命中副标题
        assertEquals("account", filterGroups(groups, "个人信息")[0].entries[0].id)
        // 命中状态值
        assertEquals("sync", filterGroups(groups, "完成")[0].entries[0].id)
        // 命中关键词
        assertEquals("sync", filterGroups(groups, "云端")[0].entries[0].id)
        assertEquals("server", filterGroups(groups, "地址")[0].entries[0].id)
    }

    @Test
    fun emptyGroupsAreDropped() {
        val r = filterGroups(groups, "不存在的词")
        assertTrue(r.isEmpty())
        // 部分分组命中时，未命中的分组被移除，保留的分组只含命中项
        val r2 = filterGroups(groups, "实例")
        assertEquals(1, r2.size)
        assertEquals("账号与设备", r2[0].title)
        assertEquals(1, r2[0].entries.size)
    }

    @Test
    fun builtCatalog_hasUniqueIdsAndAllSectionsHaveTitles() {
        val built = settingGroups("u", "d", "k", "s", "c", "y", "a", "l", "t", "f", "n")
        val ids = built.flatMap { it.entries.map { e -> e.id } }
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(built.all { it.title.isNotBlank() })
        assertTrue(built.all { g -> g.entries.isNotEmpty() })
        // 普通用户 15 个入口（无用户管理；新增天气主题与小米手环直连设置后由 13 变 15）
        assertEquals(15, ids.size)
        assertTrue(ids.all { sectionTitle(it).isNotBlank() })
        assertTrue(ids.contains(SettingIds.WEATHER_THEME))
        assertTrue(ids.contains(SettingIds.MI_BAND))
        // 管理员多出「用户管理」入口
        val adminIds = settingGroups("u", "d", "k", "s", "c", "y", "a", "l", "t", "f", "n", showUsers = true)
            .flatMap { it.entries.map { e -> e.id } }
        assertEquals(16, adminIds.size)
        assertTrue(adminIds.contains(SettingIds.USERS))
        assertTrue(adminIds.contains(SettingIds.KEYS))
        assertTrue(adminIds.contains(SettingIds.NOTIFY))
        // 普通用户看不到用户管理
        assertTrue(!ids.contains(SettingIds.USERS))
    }
}
