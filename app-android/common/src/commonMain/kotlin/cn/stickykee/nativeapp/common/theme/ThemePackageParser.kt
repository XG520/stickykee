package cn.stickykee.nativeapp.common.theme

import cn.stickykee.nativeapp.common.model.stickyJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** 主题包解析错误（面向用户的文案，导入失败时直接展示） */
sealed class ThemeParseError(message: String) : Exception(message) {
    data object Empty : ThemeParseError("主题包内容为空")
    data class Malformed(val detail: String) : ThemeParseError("主题包格式无法解析：$detail")
    data class MissingField(val field: String) : ThemeParseError("主题包缺少 $field")
}

/**
 * 主题包解析器：只依赖字符串输入（纯函数，可单测）。
 * 支持两种格式：
 *   1. 规范主题包 —— 本模块 ThemeSpec 的 JSON（zip 包内的 `theme.json` 条目，由 app 侧解压后传入）
 *   2. Web 端历史记录 —— `saved_themes` 元素 `{id,name,colors,bgFx,bgFxStrength}`（缺维度时取默认值）
 */
object ThemePackageParser {

    /** 压缩包内的规范入口文件名 */
    const val PACKAGE_ENTRY = "theme.json"

    /** 文件后缀识别（.theme.json / .json / 压缩包 .theme.zip） */
    fun isThemePackage(fileName: String): Boolean =
        fileName.endsWith(".json") || fileName.endsWith(".zip")

    fun parse(text: String): ThemeSpec {
        if (text.isBlank()) throw ThemeParseError.Empty
        val element = runCatching { stickyJson.parseToJsonElement(text) }.getOrNull()
            ?: throw ThemeParseError.Malformed("不是有效的主题包 JSON")
        if (element !is JsonObject) throw ThemeParseError.Malformed("不是有效的主题包 JSON")
        val spec = runCatching { stickyJson.decodeFromJsonElement(ThemeSpec.serializer(), element) }.getOrNull()
            ?: throw ThemeParseError.Malformed("不是有效的主题包 JSON")
        if (spec.id.isBlank()) throw ThemeParseError.MissingField("id")
        // Web 端历史字段名（bgFx / bgFxStrength）：规范字段缺失时用它补齐 bgfx，保证历史主题可直接导入
        val legacyEffect = element.stringOrNull("bgFx")
        val legacyStrength = element.intOrNull("bgFxStrength")
        val merged =
            if (spec.bgfx.effect == "none" && legacyEffect != null && legacyEffect in BgfxSpec.EFFECTS) {
                spec.copy(bgfx = BgfxSpec(effect = legacyEffect, strength = legacyStrength ?: spec.bgfx.strength))
            } else {
                spec
            }
        val normalized = merged.normalized()
        return if (normalized.name.isBlank()) normalized.copy(name = normalized.id) else normalized
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    private fun JsonObject.intOrNull(key: String): Int? =
        this[key]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }

    /** 导出主题包文本（自定义主题 / 已导入主题回写时复用） */
    fun encode(spec: ThemeSpec): String = stickyJson.encodeToString(ThemeSpec.serializer(), spec)
}
