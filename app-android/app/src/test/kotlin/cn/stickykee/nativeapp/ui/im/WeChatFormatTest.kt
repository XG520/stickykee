package cn.stickykee.nativeapp.ui.im

import cn.stickykee.nativeapp.common.api.ApiException
import org.junit.Assert.assertEquals
import org.junit.Test

/** 会话摘要 / 气泡正文 / 面向用户错误文案的回归。 */
class WeChatFormatTest {

    @Test
    fun `conversation preview maps non-text types to wechat placeholders`() {
        assertEquals("在吗？", conversationPreview("text", "在吗？", ""))
        assertEquals("[图片]", conversationPreview("image", "", ""))
        assertEquals("[语音]", conversationPreview("audio", "", ""))
        assertEquals("[仪表盘共享]", conversationPreview("share", "", "pending"))
        assertEquals("[设备]", conversationPreview("device", "", ""))
        assertEquals("[通话]", conversationPreview("call", "", ""))
    }

    @Test
    fun `recalled status wins over type in preview`() {
        assertEquals("消息已撤回", conversationPreview("image", "[图片]", "recalled"))
        assertEquals("消息已撤回", conversationPreview("text", "原文", "recalled"))
    }

    @Test
    fun `message body never renders an empty bubble`() {
        assertEquals("你好", messageBody("text", "你好"))
        assertEquals(" ", messageBody("text", ""))
        assertEquals("[图片]", messageBody("image", ""))
        assertEquals("[语音]", messageBody("audio", ""))
        assertEquals("[共享卡片]", messageBody("share", ""))
        assertEquals("[设备消息]", messageBody("device", ""))
    }

    @Test
    fun `user facing errors hide crypto and parser details`() {
        assertEquals(
            "登录已失效，请重新登录",
            ApiException.Unauthorized("401").imErrorMessage(),
        )
        assertEquals(
            "网络连接失败，请检查网络",
            ApiException.Network("timeout").imErrorMessage(),
        )
        assertEquals(
            "服务暂时不可用，请稍后重试",
            ApiException.Server("internal", "boom", 500).imErrorMessage(),
        )
        assertEquals(
            "加载失败，请重试",
            ApiException.Server("bad_request", "boom", 400).imErrorMessage(),
        )
        assertEquals(
            "加载失败，请重试",
            IllegalStateException("AES-GCM 解密失败").imErrorMessage(),
        )
    }
}
