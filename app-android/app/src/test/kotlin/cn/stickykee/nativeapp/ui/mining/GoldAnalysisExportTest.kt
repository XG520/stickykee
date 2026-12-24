package cn.stickykee.nativeapp.ui.mining

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class GoldAnalysisExportTest {
    @Test
    fun docxContainsRequiredPartsAndEscapedContent() {
        val blocks = listOf(
            DocBlock.Title("积存金 <分析> & 结论"),
            DocBlock.H1("量化决策"),
            DocBlock.Kv("操作建议", "持有（评分 5/7）"),
        )
        val bytes = buildDocx(blocks)
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                entries[e.name] = zip.readBytes().toString(Charsets.UTF_8)
                e = zip.nextEntry
            }
        }
        listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "word/_rels/document.xml.rels",
            "word/styles.xml",
            "word/document.xml",
        ).forEach { assertTrue("缺少部件 $it", entries.containsKey(it)) }

        val doc = entries.getValue("word/document.xml")
        assertTrue(doc.contains("积存金 &lt;分析&gt; &amp; 结论"))
        assertTrue(doc.contains("操作建议："))
        assertFalse(doc.contains("<分析>"))

        // 所有 XML 部件都必须是良构的，否则 Word / WPS 会报「文件已损坏」
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        entries.values.forEach { xml ->
            factory.newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8))
        }
    }

    @Test
    fun fileNameAndXmlEscape() {
        assertEquals("积存金分析结论-20261224-221900.docx", analysisDocFileName("20261224-221900"))
        assertEquals("a&amp;b&lt;c&gt;&quot;d&apos;", xmlEscape("a&b<c>\"d'"))
        assertEquals("ab", xmlEscape("a\u0001b"))
    }
}