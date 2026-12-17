package cn.stickykee.nativeapp.ui.launcher

import cn.stickykee.nativeapp.common.card.CardPackageParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CardPluginAssetsTest {

    private fun cardsDir(): File {
        val candidates = listOf(
            File("src/main/assets/cards"),
            File("app/src/main/assets/cards"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: error("找不到内置卡片包目录")
    }

    @Test
    fun bundledCardsParseAndHaveUniqueIds() {
        val files = cardsDir().listFiles { f -> f.isFile && f.name.endsWith(".card.json") }.orEmpty()
        assertTrue("至少应内置 3 个示例卡片包", files.size >= 3)
        val specs = files.map { file ->
            val spec = CardPackageParser.parse(file.readText(Charsets.UTF_8))
            assertTrue("卡片包 ${file.name} 缺少 id", spec.id.isNotBlank())
            assertTrue("卡片包 ${file.name} 元素为空", spec.elements.isNotEmpty())
            spec
        }
        assertEquals(specs.size, specs.map { it.id }.toSet().size)
        assertTrue(specs.any { !it.needEntity })
        assertTrue(specs.any { it.needEntity })
    }
}