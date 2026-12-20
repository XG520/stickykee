# ============================================================================
# StickyKee 原生客户端 R8 / ProGuard 规则
# 口径：第三方 SDK（高德 / ML Kit / Ktor / 序列化）靠 JNI 或反射回调，必须保留；
#       业务代码可安全收缩，未被引用的类 / 资源由 R8 与 shrinkResources 剥离。
# ============================================================================

# ---- 通用：native 方法、JNI 回调不被改名 ----
-keepclasseswithmembernames class * {
    native <methods>;
}

# ---- Android 组件：Manifest 声明的 Activity / Service / Receiver / Provider 入口保留 ----
-keep public class * extends android.app.Activity
-keep public class * extends androidx.appcompat.app.AppCompatActivity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends androidx.fragment.app.Fragment

# ---- WebView JS 桥：@JavascriptInterface 方法由 JS 反射调用，禁止收缩 / 改名 ----
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ---- kotlinx.serialization：@Serializable 模型及其生成的 Serializer 保留 ----
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature, Exceptions
-keepclasseswithmembers class **.* {
    @kotlinx.serialization.Serializable <fields>;
}
-keep class cn.stickykee.nativeapp.common.** { *; }
-keep class cn.stickykee.nativeapp.common.**$serializer { *; }
-keep class **$$serializer { *; }
-keepclasseswithmembers class ** {
    kotlinx.serialization.descriptors.SerialDescriptor getDescriptor();
    *** write$$serializer(...);
}

# ---- 高德地图 / 定位 / 搜索 / 导航：JNI 实体与回调接口全保留 ----
# 注意：定位 SDK 反射入口在 com.amap.location / com.amap.apis，不能只保留 com.amap.api。
-keep class com.amap.** { *; }
-keep class com.autonavi.** { *; }
-keep class com.loc.** { *; }
-keepclassmembers class ** {
    public <init>(...);
}

# ---- ML Kit 条码识别：模型由 assets 加载，回调类保留 ----
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-keep class com.google.vision.** { *; }

# ---- Ktor / 序列化运行时 ----
-keep class io.ktor.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class kotlinx.datetime.** { *; }

# ---- AndroidX 运行时：生命周期 / DataStore / CameraX（Compose 运行时由其自带消费规则保留）----
-keep class androidx.activity.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.datastore.** { *; }
-keep class androidx.camera.** { *; }

# ---- 可选依赖 / 非 Android 平台类：仅在 JVM/调试路径引用，缺类不影响运行，静默告警 ----
-dontwarn com.amap.ams.gnss.GnssSoftLocator
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn net.jafama.FastMath

# ---- 枚举 / 注解反射安全 ----
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations

# ---- 调试信息剥离：release 不保留行号表，减小 dex ----
-renamesourcefileattribute SourceFile
-keepattributes SourceFile, LineNumberTable
