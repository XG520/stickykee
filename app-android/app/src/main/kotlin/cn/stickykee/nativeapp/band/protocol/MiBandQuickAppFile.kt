package cn.stickykee.nativeapp.band.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** 手环内已安装的快应用信息。 */
data class BandInstalledApp(
    val id: String,
    val name: String,
    val sha: ByteArray,
)

/** Vela 快应用 RPK 包解析：读取 manifest.json 校验 watch 类型并提取包名/版本信息。 */
object MiBandQuickAppFile {

    data class Meta(
        val packageName: String,
        val name: String,
        val versionName: String,
        val versionCode: Int,
    )

    private const val MAX_MANIFEST_SIZE = 1024 * 1024

    fun parse(bytes: ByteArray): Meta? {
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) return null
        val manifest = readManifest(bytes) ?: return null
        return runCatching {
            val obj = Json.parseToJsonElement(manifest).jsonObject
            val pkg = obj["package"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val versionName = obj["versionName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val versionCode = obj["versionCode"]?.jsonPrimitive?.intOrNull ?: 0
            val deviceTypes = obj["deviceTypeList"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                ?: emptyList()
            if (pkg.isEmpty() || name.isEmpty() || versionName.isEmpty() || "watch" !in deviceTypes) {
                null
            } else {
                Meta(pkg, name, versionName, versionCode)
            }
        }.getOrNull()
    }

    private fun readManifest(bytes: ByteArray): String? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name == "manifest.json") {
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        if (out.size() > MAX_MANIFEST_SIZE) return null
                    }
                    return out.toString(Charsets.UTF_8.name())
                }
            }
        }
        return null
    }
}
