import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// 从 local.properties 读取高德 Key（自编译时用户自己填写）
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val amapKey: String = localProps.getProperty("AMAP_KEY") ?: ""

// 版本号单一来源：app-android/version.json
val versionFile = rootProject.file("version.json")
val versionText = if (versionFile.exists()) versionFile.readText() else ""
val appVersionCode: Int =
    Regex("\"versionCode\"\\s*:\\s*(\\d+)").find(versionText)?.groupValues?.get(1)?.toIntOrNull() ?: 1
val appVersionName: String =
    Regex("\"versionName\"\\s*:\\s*\"([^\"]+)\"").find(versionText)?.groupValues?.get(1) ?: "2.0.0"

// 独立签名（app-android/keystore/keystore.properties，缺失时产出未签名 release 包）
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "cn.stickykee.nativeapp"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        applicationId = "cn.stickykee.nativeapp"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersionName

        // 注入高德 Key 到 Manifest 占位符 ${AMAP_KEY}
        manifestPlaceholders["AMAP_KEY"] = amapKey
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystoreProps.getProperty("storeFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

// 高德在 Maven Central 只发 JAR（内含 .so），而 AGP 不会从 JAR 抽取 native 库：
// 所以把 .so 解包到 build/amap-jniLibs 并登记为 jniLibs 源，否则地图不会渲染。
val amapBundle = configurations.create("amapBundle")
val amapNativeDir = layout.buildDirectory.dir("amap-jniLibs")
val extractAmapNative = tasks.register("extractAmapNative") {
    val jarProvider = amapBundle.filesProvider()
    val outDir = amapNativeDir
    doLast {
        val jar = jarProvider.get().single()
        if (!jar.exists()) return@doLast
        java.util.zip.ZipFile(jar).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.startsWith("lib/") }
                .forEach { e ->
                    val abi = e.name.substring(4).substringBefore('/')
                    val out = outDir.get().asFile.resolve(abi).resolve(e.name.substringAfterLast('/'))
                    out.parentFile.mkdirs()
                    out.outputStream().use { zip.getInputStream(e).copyTo(it) }
                }
        }
    }
}
android.sourceSets.getByName("main").jniLibs.srcDir(amapNativeDir)
tasks.matching { it.name.contains("JniLibs") }.configureEach { dependsOn(extractAmapNative) }

dependencies {
    implementation(project(":common"))
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.ui)
    implementation(compose.components.resources)
    // 图标全集：Tab/入口图标使用 Material Icons（extended）
    implementation(compose.materialIconsExtended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.core.ktx)

    // 高德地图（自编译时用户在 local.properties 填自己的 Key）
    implementation(libs.amap.bundle)
    amapBundle(libs.amap.bundle)



    // 扫码：CameraX 预览 + ML Kit bundled 条码识别（模型随 APK 打包，不依赖 GMS）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)

    // 语音通话：Opus 编解码（Android JNI，随 APK 打包各 ABI 的 libopus）
    implementation(libs.kopus)
}
