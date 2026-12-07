#!/usr/bin/env bash
# 原生 Android 客户端（app-android/）容器内编译入口。
# 由 Dockerfile.native-builder 的 ENTRYPOINT 调用；产物分发到 /src/release/。
#   - /src/release/stickykee-native.apk   原生 APK（applicationId=cn.stickykee.nativeapp）
#   - /src/release/app_version.txt        版本 sidecar（取自 app-android/version.json 的 versionName）
# 通过环境变量 AMAP_KEY 注入高德 Key（或复用打包机 app-android/local.properties 里已有的 AMAP_KEY）。
set -Eeuo pipefail
cd /src/app-android

# ---------- 版本校验（version.json） ----------
VERSION="$(sed -n 's/.*"versionName"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' version.json | head -1)"
CODE="$(sed -n 's/.*"versionCode"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p' version.json | head -1)"
[[ -n "$VERSION" ]] || { echo "[native] 无法从 version.json 提取 versionName" >&2; exit 1; }
echo "[native] 原生客户端版本 $VERSION (versionCode ${CODE:-?})"

# ---------- 发布签名检查 ----------
[[ -f keystore/keystore.properties ]] || { echo "[native] 缺 keystore/keystore.properties（发布签名，打包机自行放置）" >&2; exit 1; }

# ---------- local.properties：sdk.dir 用容器内 SDK；AMAP_KEY 取环境变量或已有 ----------
EXISTING_KEY="$(grep '^AMAP_KEY=' local.properties 2>/dev/null | cut -d= -f2- || true)"
AMAP_KEY="${AMAP_KEY:-${EXISTING_KEY:-}}"
{
  echo "sdk.dir=$ANDROID_HOME"
  echo "AMAP_KEY=$AMAP_KEY"
} > local.properties

# ---------- 阿里云镜像注入（不改源码 settings.gradle.kts，保持源码对所有自编译者中立） ----------
# 国内打包机访问 google()/mavenCentral() 慢或不通，这里在 settingsEvaluated 阶段把仓库
# 替换为阿里云镜像 + 高德官方仓库（map3d 等仅高德有，aliyun 版本不全）。
cat > /tmp/init-native.gradle <<'EOF'
settingsEvaluated { settings ->
    def useMirrors = { repos ->
        repos.clear()
        repos.maven { url 'https://maven.aliyun.com/repository/google' }
        repos.maven { url 'https://maven.aliyun.com/repository/central' }
        repos.maven { url 'https://maven.aliyun.com/repository/public' }
        repos.maven { url 'https://repository.amap.com/repository/amap-android/' }
    }
    useMirrors(settings.pluginManagement.repositories)
    useMirrors(settings.dependencyResolutionManagement.repositories)
}
EOF

echo "[native] gradle assembleRelease"
gradle assembleRelease --no-daemon \
  --init-script /tmp/init-native.gradle \
  -Dorg.gradle.java.home=/usr/lib/jvm/java-17-openjdk-amd64 \
  --stacktrace --console=plain

APK="app/build/outputs/apk/release/app-release.apk"
[[ -s "$APK" ]] || { echo "[native] 构建失败：未产出 $APK" >&2; exit 1; }
mkdir -p /src/release
cp -f "$APK" /src/release/stickykee-native.apk
# 注意：不能写 release/app_version.txt —— 那是旧 APK 的 sidecar（且已入库），
# 新原生客户端用独立 sidecar，避免污染旧下载口的版本检测。
printf '%s\n' "$VERSION" > /src/release/app_version_native.txt
echo "[native] 完成：/src/release/stickykee-native.apk（版本 $VERSION）"
