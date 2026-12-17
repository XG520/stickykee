package cn.stickykee.nativeapp.ui.shopping

import cn.stickykee.nativeapp.common.model.ShoppingItem
import cn.stickykee.nativeapp.common.model.stickyJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoppingModelTest {
    /** 对齐服务端 store.ShoppingItem 的真实返回字段（无 category/checked/purchased）。 */
    @Test
    fun decodesServerShoppingItem() {
        val json = """{"id":2,"item_id":5,"name":"被子","quantity":1,"unit":"件","note":"换季","done":true,"created_by":"tutu","created_at":"2026-11-30 15:35:17","done_at":"2026-12-01 15:08:40"}"""
        val item = stickyJson.decodeFromString(ShoppingItem.serializer(), json)
        assertEquals(2L, item.id)
        assertEquals(5L, item.itemId)
        assertEquals("被子", item.name)
        assertEquals(1.0, item.quantity, 0.0001)
        assertEquals("件", item.unit)
        assertEquals("换季", item.note)
        assertTrue(item.done)
        assertEquals("2026-12-01 15:08:40", item.doneAt)
    }

    @Test
    fun decodesPendingManualItemWithDefaults() {
        val json = """{"id":9,"item_id":0,"name":"牛奶","quantity":2.5,"unit":"盒","note":"","done":false,"created_by":"","created_at":"","done_at":""}"""
        val item = stickyJson.decodeFromString(ShoppingItem.serializer(), json)
        assertFalse(item.done)
        assertEquals(0L, item.itemId)
        assertEquals(2.5, item.quantity, 0.0001)
    }
}