package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.api.MessageGate
import cn.stickykee.nativeapp.common.event.EventBus
import cn.stickykee.nativeapp.common.model.LauncherItem
import cn.stickykee.nativeapp.common.model.LauncherLayout
import cn.stickykee.nativeapp.common.model.LauncherPage
import cn.stickykee.nativeapp.common.model.isFoldableItem
import cn.stickykee.nativeapp.common.model.itemKey
import cn.stickykee.nativeapp.common.model.normalizeLauncherItem
import cn.stickykee.nativeapp.common.model.stickyJson
import cn.stickykee.nativeapp.common.storage.KeyValueStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FolderTestKv : KeyValueStore {
    val map = mutableMapOf<String, String>()
    private val flow = MutableStateFlow<Map<String, String>>(emptyMap())
    override suspend fun getString(key: String): String? = map[key]
    override suspend fun putString(key: String, value: String) {
        if (value.isBlank()) map.remove(key) else map[key] = value
        flow.value = map.toMap()
    }
    override suspend fun remove(key: String) {
        map.remove(key)
        flow.value = map.toMap()
    }
    override suspend fun clear() {
        map.clear()
        flow.value = emptyMap()
    }
    override fun observe(): Flow<Map<String, String>> = flow
}

class LauncherFolderTest {

    private suspend fun storeWith(items: List<LauncherItem>, dock: List<LauncherItem> = emptyList()): LauncherLayoutStore {
        val kv = FolderTestKv()
        val seed = LauncherLayout(pages = listOf(LauncherPage("p1", "仪表盘", items)), dock = dock)
        kv.putString("launcher_apk_cache", stickyJson.encodeToString(LauncherLayout.serializer(), seed))
        val store = LauncherLayoutStore(kv, MessageGate(), EventBus())
        store.loadFromCache()
        return store
    }

    private fun icon(id: String, slot: Int = -1) = LauncherItem(kind = "icon", entityId = id, slot = slot)
    private fun app(id: String, slot: Int = -1) = LauncherItem(kind = "app", appId = id, slot = slot)

    @Test
    fun folderKeyAndNormalizeOnlyKeepFlatFoldableChildren() = runBlocking {
        val a = icon("light.a")
        val folder = normalizeLauncherItem(
            LauncherItem(
                kind = "folder",
                uid = "f1",
                name = "客厅",
                children = listOf(a, a, app("chat"), LauncherItem(kind = "preset", presetId = "clock")),
            ),
        )
        assertEquals("folder:f1", itemKey(folder))
        assertEquals(1, folder.w)
        assertEquals(1, folder.h)
        assertEquals(2, folder.children.size)
        assertEquals(listOf(itemKey(a), "app:chat"), folder.children.map(::itemKey))
        assertTrue(isFoldableItem(a))
        assertTrue(isFoldableItem(app("chat")))
        assertTrue(!isFoldableItem(folder))
        // 序列化往返保留组名与成员（云端布局直接存 JSON）
        val encoded = stickyJson.encodeToString(LauncherLayout.serializer(), LauncherLayout(
            pages = listOf(LauncherPage("p1", "1", listOf(folder))),
        ))
        val decoded = stickyJson.decodeFromString(LauncherLayout.serializer(), encoded)
        val back = decoded.pages[0].items[0]
        assertEquals("客厅", back.name)
        assertEquals(2, back.children.size)
        assertEquals("folder:f1", itemKey(back))
    }

    @Test
    fun createFolderReplacesSourceAtSameSlotAndKeepsOthers() = runBlocking {
        val store = storeWith(listOf(icon("light.a", 0), app("chat", 1)))
        val err = store.createFolderFromItem("p1", "icon:light.a", "f1", "我的组")
        assertNull(err)
        val items = store.layout!!.pages[0].items
        assertEquals(2, items.size)
        val folder = items.first { it.kind == "folder" }
        assertEquals(0, folder.slot)
        assertEquals("我的组", folder.name)
        assertEquals("icon:light.a", itemKey(folder.children.single()))
        assertNull(items.firstOrNull { itemKey(it) == "icon:light.a" })
        assertNotNull(items.firstOrNull { itemKey(it) == "app:chat" })
    }

    @Test
    fun moveIntoFolderRemovesFromSourcePageAndDock() = runBlocking {
        val store = storeWith(
            items = listOf(
                LauncherItem(kind = "folder", uid = "f1", slot = 0, children = listOf(icon("light.a"))),
                icon("light.b", 1),
                app("chat", 2),
            ),
            dock = listOf(icon("switch.dock")),
        )
        val err = store.moveItemsToFolder("folder:f1", listOf("icon:light.b", "app:chat", "icon:switch.dock"))
        assertNull(err)
        val page = store.layout!!.pages[0]
        val folder = page.items.first { it.kind == "folder" }
        assertEquals(4, folder.children.size)
        // 桌面和 dock 的源条目已被移走，不重复留存
        assertEquals(1, page.items.size)
        assertTrue(store.layout!!.dock.isEmpty())
        // 重复移入不会产生重复成员
        store.moveItemsToFolder("folder:f1", listOf("icon:light.b"))
        val again = store.layout!!.pages[0].items.first { it.kind == "folder" }
        assertEquals(4, again.children.size)
    }

    @Test
    fun removeChildRestoresToDesktopAndDeletesEmptyFolder() = runBlocking {
        val store = storeWith(listOf(
            LauncherItem(
                kind = "folder", uid = "f1", slot = 0,
                children = listOf(icon("light.a"), app("chat")),
            ),
            icon("light.b", 1),
        ))
        assertNull(store.removeFolderChild("folder:f1", "icon:light.a"))
        var page = store.layout!!.pages[0]
        assertEquals(3, page.items.size) // 组 + 原有图标 + 归还的图标
        assertEquals(1, page.items.first { it.kind == "folder" }.children.size)
        // 移出最后一个成员：空组自动消失，成员回到桌面，不丢图标
        assertNull(store.removeFolderChild("folder:f1", "app:chat"))
        page = store.layout!!.pages[0]
        assertEquals(0, page.items.count { it.kind == "folder" })
        assertEquals(setOf("icon:light.a", "app:chat", "icon:light.b"), page.items.map(::itemKey).toSet())
    }

    @Test
    fun dissolveFolderRestoresAllChildrenWithoutLoss() = runBlocking {
        val children = listOf(icon("light.a"), icon("light.b"), app("chat"))
        val store = storeWith(listOf(
            LauncherItem(kind = "folder", uid = "f1", slot = 0, children = children),
            icon("light.c", 1),
        ))
        assertNull(store.dissolveFolder("folder:f1"))
        val items = store.layout!!.pages[0].items
        assertEquals(setOf("icon:light.c", "icon:light.a", "icon:light.b", "app:chat"), items.map(::itemKey).toSet())
        // 没有槽位重叠
        assertEquals(items.size, items.map { it.slot }.toSet().size)
    }

    @Test
    fun deletingFolderInBatchRestoresChildrenInsteadOfDroppingThem() = runBlocking {
        val store = storeWith(listOf(
            LauncherItem(kind = "folder", uid = "f1", slot = 0, children = listOf(icon("light.a"), app("chat"))),
            icon("light.b", 1),
        ))
        assertNull(store.removeItems(listOf("folder:f1", "icon:light.b")))
        val items = store.layout!!.pages.flatMap { it.items }
        assertEquals(setOf("icon:light.a", "app:chat"), items.map(::itemKey).toSet())
    }

    @Test
    fun folderIsRejectedFromDock() = runBlocking {
        val store = storeWith(listOf(
            LauncherItem(kind = "folder", uid = "f1", slot = 0, children = listOf(icon("light.a"))),
        ))
        val err = store.moveItemToDock("p1", "folder:f1", 0)
        assertNotNull(err)
        assertTrue(store.layout!!.dock.isEmpty())
        assertEquals(1, store.layout!!.pages[0].items.size)
    }
}