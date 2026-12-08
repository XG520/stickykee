pluginManagement {
    repositories {
        // 国内镜像优先：直连 google()/mavenCentral() 在本机会卡在依赖下载
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        // 国内镜像优先；高德 SDK 在 Maven Central 同样可经阿里云 public 镜像获取
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "StickyKeeNative"

include(":common")
include(":app")
