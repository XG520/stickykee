pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        // 高德地图 SDK Maven 仓库（自编译时拉取 com.amap.api:*）
        maven("https://repository.amap.com/repository/amap-android/")
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // 高德地图 SDK（自编译时拉取 com.amap.api:*）
        maven("https://repository.amap.com/repository/amap-android/")
        maven("https://maven.aliyun.com/repository/public")
    }
}

rootProject.name = "StickyKeeNative"

include(":common")
include(":app")
