package cn.stickykee.nativeapp.common.card

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CardPackageParserTest {

    private val minimal = """
        {
          "id": "demo_card",
          "name": "演示卡片",
          "author": "tester",
          "version": 2,
          "w": 2,
          "h": 1,
          "needEntity": true,
          "domains": ["sensor", "light"],
          "icon": "sensors",
          "tapAction": "toggle",
          "elements": [
            {"type": "row", "weight": 1, "children": [
              {"type": "icon", "icon": "sensors", "color": "accent"},
              {"type": "text", "text": "{name}", "color": "#FF112233", "weight": 1}
            ]}
          ]
        }
    """.trimIndent()

    @Test
    fun parsesValidPackage() {
        val spec = CardPackageParser.parse(minimal)
        assertEquals("demo_card", spec.id)
        assertEquals("演示卡片", spec.name)
        assertEquals(2, spec.version)
        assertEquals(2, spec.w)
        assertEquals(1, spec.h)
        assertTrue(spec.needEntity)
        assertEquals(listOf("sensor", "light"), spec.domains)
        assertEquals("toggle", spec.tapAction)
        assertEquals(1, spec.elements.size)
        assertEquals("row", spec.elements[0].type)
        assertEquals(2, spec.elements[0].children.size)
        assertEquals("icon", spec.elements[0].children[0].type)
        assertEquals("text", spec.elements[0].children[1].type)
        assertEquals("ext:demo_card", CardPackageParser.presetIdOf(spec.id))
        assertEquals("demo_card", CardPackageParser.packageIdOf("ext:demo_card"))
    }

    @Test
    fun roundTripsThroughEncode() {
        val spec = CardPackageParser.parse(minimal)
        val again = CardPackageParser.parse(CardPackageParser.encode(spec))
        assertEquals(spec, again)
    }

    @Test
    fun rejectsInvalidFields() {
        fun fails(mutator: (String) -> String) {
            assertThrows(CardPackageException::class.java) {
                CardPackageParser.parse(mutator(minimal))
            }
        }
        fails { it.replace("\"demo_card\"", "\"bad id!\"") }
        fails { it.replace("\"toggle\"", "\"reboot\"") }
        fails { it.replace("\"#FF112233\"", "\"red\"") }
        fails { it.replace("\"sensor\"", "\"Sensor-Domain\"") }
        fails { it.replace("\"type\": \"row\"", "\"type\": \"webview\"") }
        fails { it.replace("\"type\": \"row\"", "\"type\": \"row\", \"align\": \"diagonal\"") }
        fails { it.replace("\"w\": 2", "\"w\": 9") }
    }

    @Test
    fun rejectsEmptyElementsAndDeepNesting() {
        assertThrows(CardPackageException::class.java) {
            CardPackageParser.parse("""{"id":"empty_card","name":"空卡","elements":[]}""")
        }
        var nested = """{"type":"text","text":"x"}"""
        repeat(8) { nested = """{"type":"column","children":[$nested]}""" }
        assertThrows(CardPackageException::class.java) {
            CardPackageParser.parse("""{"id":"deep_card","name":"深卡","elements":[$nested]}""")
        }
    }

    @Test
    fun parsesAssetElementsAndCollectsRefs() {
        val json = """
            {
              "id": "asset_card",
              "name": "素材卡片",
              "w": 2,
              "h": 2,
              "backgroundImage": "bg.png",
              "scrim": "#66000000",
              "preview": "preview.webp",
              "elements": [
                {"type": "box", "align": "center", "valign": "end", "children": [
                  {"type": "image", "src": "icons/logo.jpg", "fit": "contain", "width": 36, "height": 36}
                ]}
              ]
            }
        """.trimIndent()
        val spec = CardPackageParser.parse(json)
        assertEquals("bg.png", spec.backgroundImage)
        assertEquals("#66000000", spec.scrim)
        assertEquals("preview.webp", spec.preview)
        assertEquals("box", spec.elements[0].type)
        val img = spec.elements[0].children[0]
        assertEquals("image", img.type)
        assertEquals("icons/logo.jpg", img.src)
        assertEquals("contain", img.fit)
        assertEquals(36f, img.width)
        assertEquals(36f, img.height)
        assertEquals(listOf("bg.png", "preview.webp", "icons/logo.jpg"), spec.assetRefs())
        assertEquals(spec, CardPackageParser.parse(CardPackageParser.encode(spec)))
    }

    @Test
    fun rejectsInvalidAssetPathsAndMissingImageSrc() {
        fun fails(json: String) {
            assertThrows(CardPackageException::class.java) { CardPackageParser.parse(json) }
        }
        fails("""{"id":"a_card","name":"A","backgroundImage":"../secret.png","elements":[{"type":"text","text":"x"}]}""")
        fails("""{"id":"a_card","name":"A","backgroundImage":"/abs/bg.png","elements":[{"type":"text","text":"x"}]}""")
        fails("""{"id":"a_card","name":"A","backgroundImage":"bg.gif","elements":[{"type":"text","text":"x"}]}""")
        fails("""{"id":"a_card","name":"A","preview":"preview.svg","elements":[{"type":"text","text":"x"}]}""")
        fails("""{"id":"a_card","name":"A","elements":[{"type":"image"}]}""")
        fails("""{"id":"a_card","name":"A","elements":[{"type":"image","src":"../x.png"}]}""")
        fails("""{"id":"a_card","name":"A","elements":[{"type":"image","src":"x.png","fit":"tile"}]}""")
        fails("""{"id":"a_card","name":"A","elements":[{"type":"box","children":[{"type":"image","src":"x.png"}],"valign":"middle"}]}""")
    }

    @Test
    fun recognizesPackageEntryNames() {
        assertTrue(CardPackageParser.isPackageFileName("foo.card.json"))
        assertTrue(CardPackageParser.isPackageFileName("card.json"))
        assertTrue(CardPackageParser.isPackageFileName("bundle.zip"))
    }
}