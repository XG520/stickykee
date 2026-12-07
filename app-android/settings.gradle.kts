pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.aliyun.com/repository/public")
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // 高德 SDK 走 Maven Central（官方推荐），阿里云为国内镜像
        maven("https://maven.aliyun.com/repository/public")
    }
}

rootProject.name = "StickyKeeNative"

include(":common")
include(":app")
