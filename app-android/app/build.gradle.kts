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
    Regex("\"versionName\"\\s*:\\s*\"([^\"]+)\"").find(versionText)?.groupValues?.get(1) ?: "0.0.1"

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

        // 包体优化：只打 arm64-v8a（高德 .so 只有 arm 系，x86/x86_64 那份是纯浪费）
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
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
        // debug 也用仓库内的统一调试 key（SHA1 ED:3E:E4:D0…）：各机器 ~/.android/debug.keystore
        // 不一致会造成高德 SHA1 对不上，且同一设备上无法覆盖安装（签名冲突）。
        val debugKs = rootProject.file("keystore/debug.keystore")
        if (debugKs.exists()) {
            create("debugUnified") {
                storeFile = debugKs
                storePassword = keystoreProps.getProperty("debug_store_password") ?: "android"
                keyAlias = keystoreProps.getProperty("debug_key_alias") ?: "androiddebugkey"
                keyPassword = keystoreProps.getProperty("debug_key_password") ?: "android"
            }
        }
    }

    buildTypes {
        debug {
            val unified = signingConfigs.findByName("debugUnified")
            if (unified != null) signingConfig = unified
        }
        release {
            // R8 代码收缩 + 资源压缩：剥离未引用的类 / 图标 / 资源，同步缩小 dex 与安装体积
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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
    testOptions {
        // 纯 JVM 单测中 android.util.Log 等桩方法返回默认值（不抛 not mocked）
        unitTests.isReturnDefaultValues = true
    }
    lint {
        // AGP 8.7.3 的 lint 内嵌 Kotlin 2.0 编译器，读不了 Kotlin 2.2/2.3 的元数据
        // （报 "Module was compiled with an incompatible version of Kotlin"），
        // 会卡住 release 打包。lint 不参与产物，这里只关 release 检查。
        checkReleaseBuilds = false
    }
    packaging {
        resources {
            // 高德是 JAR 依赖：jar 内的 assets/ 会作为 java resource 被二次写进 APK，
            // 与下面解包出来的 assets 源同名冲突（assets/AZURE.png）。
            // 只保留解包目录这一份产物；.so 仍靠 extractAmapNative 走 jniLibs。
            excludes += listOf("assets/**")
            // 裁剪签名 / 元信息冗余：许可证、依赖清单、Kotlin 模块描述符不进包
            excludes += listOf(
                "META-INF/*.kotlin_module",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.version",
            )
        }
        jniLibs {
            // 16 KB 页对齐（Android 15+ 设备 / Play 要求）：.so 保持未压缩存储，
            // 由 AGP 按 16 KB 边界对齐写入 APK，避免系统弹出「不符合 16 KB 对齐要求」。
            useLegacyPackaging = false
        }
    }
}

// 高德在 Maven Central 只发 JAR（.so 与 assets 都在 jar 内），而 AGP 不会从 JAR 抽取：
// 解包到 build/amap-jniLibs 与 build/amap-assets，再登记为 jniLibs / assets 源，否则地图不渲染。
val amapBundleCfg = configurations.create("amapBundle") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isVisible = false
}
// 先声明依赖，再取 FileCollection；且保持惰性（不在配置阶段解析）
dependencies.add(amapBundleCfg.name, libs.amap.navi.bundle)
val amapTrees = amapBundleCfg.incoming.artifactView { }.files.elements
    .map { locations -> locations.map { zipTree(it.asFile) } }
val amapNativeDir = layout.buildDirectory.dir("amap-jniLibs")
val amapAssetsDir = layout.buildDirectory.dir("amap-assets")

val extractAmapNative = tasks.register<Copy>("extractAmapNative") {
    from(amapTrees) {
        include("lib/**")
        includeEmptyDirs = false
        eachFile { path = path.removePrefix("lib/") }
    }
    into(amapNativeDir)
}

val extractAmapAssets = tasks.register<Copy>("extractAmapAssets") {
    from(amapTrees) {
        include("assets/**")
        includeEmptyDirs = false
        eachFile { path = path.removePrefix("assets/") }
    }
    into(amapAssetsDir)
}

android.sourceSets.getByName("main").jniLibs.srcDir(amapNativeDir)
android.sourceSets.getByName("main").assets.srcDir(amapAssetsDir)
// 只挂到 AGP 的 merge* 任务上（注意：不能用 contains("Assets")，否则会匹配到 extractAmapAssets 自身形成环）
tasks.matching {
    it.name == "preBuild" ||
        (it.name.startsWith("merge") && (it.name.contains("Assets") || it.name.contains("JniLibFolders")))
}.configureEach { dependsOn(extractAmapNative, extractAmapAssets) }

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

    // 高德地图+定位+搜索组合包（不含内置导航引擎；一键导航走系统地图 App）
    implementation(libs.amap.navi.bundle)



    // 扫码：CameraX 预览 + ML Kit bundled 条码识别（模型随 APK 打包，不依赖 GMS）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)

    // 语音通话：Opus 编解码（Android JNI，随 APK 打包各 ABI 的 libopus）
    implementation(libs.kopus)

    // 布局回归测试（dock / 网格排布规则）
    testImplementation(libs.junit)
}
