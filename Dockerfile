# syntax=docker/dockerfile:1
# 归祺 Sticky Kee —— 前后端单镜像（Go 直接托管前端静态产物，同源免代理）。
# 在仓库根（本文件所在目录）执行：
#   docker build -t stickynuo:latest .
#   docker run -d --name stickynuo --network host -v stickynuo-data:/data \
#     -e SN_JWT_SECRET=<改成随机串> --restart unless-stopped stickynuo:latest

# ---------- 前端构建（npmmirror 国内源） ----------
FROM node:20-alpine AS web
WORKDIR /web
RUN npm config set registry https://registry.npmmirror.com
COPY app/package.json app/package-lock.json ./
# --ignore-scripts：跳过 onnxruntime-node 的 postinstall（仅 Node 端推理用，
# 浏览器构建不需要；其安装脚本需直连国外源下载二进制，国内网络会失败）。
# esbuild/rollup 的 linux 二进制走 optionalDependencies 预编译包，无需脚本。
RUN npm ci --no-audit --no-fund --ignore-scripts
COPY app/ ./
RUN npm run build

# ---------- 后端构建（goproxy.cn 国内代理，静态编译） ----------
FROM golang:1.26-alpine AS build
WORKDIR /src
ENV CGO_ENABLED=0 GOPROXY=https://goproxy.cn,direct
COPY server/go.mod server/go.sum ./
RUN go mod download
COPY server/ ./
RUN go build -trimpath -ldflags="-s -w" -o /out/stickynuo ./cmd/server

# ---------- APK 版本 sidecar：构建期自动提取，无需人工维护 ----------
# 版本号由 scripts/bump-version.ps1 保证 app/package.json 与 build.gradle versionName
# 同步，故从 package.json 提取即等价于 APK 实际版本（.dockerignore 排除了 apk/ 目录，
# build.gradle 不在构建上下文，故不直接读它）。
# 历史事故：手工打包漏改 release/app_version.txt，镜像内 sidecar 停留旧版，
# /api/v1/app/info 一直报旧版本，客户端误判「已是最新」。
FROM alpine:3.20 AS apkver
ARG APK_VERSION_JSON=app/package.json
ARG APK_VERSION_KEY=version
COPY ${APK_VERSION_JSON} /tmp/version.json
RUN v=$(sed -n 's/.*"'${APK_VERSION_KEY}'"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' /tmp/version.json | head -1) \
 && { [ -n "$v" ] || { echo "FATAL: 无法从 ${APK_VERSION_JSON} 提取 ${APK_VERSION_KEY}" >&2; exit 1; }; } \
 && printf '%s\n' "$v" > /tmp/app_version.txt
# 新原生客户端（app-android/version.json）版本：独立 sidecar，供 /api/v1/app/info 的
# native* 字段使用；与旧 APK 的 1.x 版本线互不干扰。
COPY app-android/version.json /tmp/native-version.json
RUN nv=$(sed -n 's/.*"versionName"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' /tmp/native-version.json | head -1) \
 && { [ -n "$nv" ] || { echo 'FATAL: 无法从 app-android/version.json 提取 versionName' >&2; exit 1; }; } \
 && printf '%s\n' "$nv" > /tmp/app_version_native.txt

# ---------- 运行层：单二进制 + 前端产物，数据统一落 /data 卷 ----------
FROM alpine:3.20
RUN apk add --no-cache ca-certificates tzdata \
 && addgroup -g 10001 sn && adduser -D -u 10001 -G sn sn
# 预建数据目录并授予 sn 用户：命名卷/匿名卷首次挂载时继承该目录属主，
# 否则卷目录为 root 所有，非 root 进程无法创建 SQLite 库，启动即失败。
RUN mkdir -p /data && chown -R sn:sn /data
WORKDIR /app
COPY --from=build /out/stickynuo ./stickynuo
COPY --from=web /web/dist ./dist
# 安卓 App 安装包打进镜像（/var/apk/，非挂载卷：随镜像更新自带最新 APK）：
# 设置页「系统信息」与 /api/v1/app/download 提供下载。构建镜像前需先产出 APK
# 并复制到仓库根 release/stickykee-app.apk：
#   apk/android $ ./gradlew assembleDebug
#   $ mkdir -p release && cp apk/android/app/build/outputs/apk/debug/app-debug.apk release/stickykee-app.apk
# 无 APK 时此 COPY 会构建失败——按需注释掉下行与 SN_APK_FILE。
ARG APK_SRC=release/stickykee-app.apk
COPY ${APK_SRC} /var/apk/stickykee-app.apk
# 新原生客户端 APK（applicationId cn.stickykee.nativeapp）单独落在 /var/apk/，由
# /api/v1/app/download-native 提供，与旧 APK 下载口互不影响。
# 两包可同时存在：旧口始终发旧包，新口始终发新包，旧客户端因此不会被误提示升级。
# COPY 要求文件存在：deploy.sh 会在缺失时落一个 0 字节占位文件，服务端对 0 字节
# 返回 404「APK 未随服务端发布」，不会提供坏包。
ARG APK_SRC_NATIVE=release/stickykee-native.apk
COPY ${APK_SRC_NATIVE} /var/apk/stickykee-native.apk
# APK 版本 sidecar：由上面 apkver 阶段在构建期从 app/package.json 自动生成，
# 后端 /api/v1/app/info 读它向 APK 客户端发布新版本号；不再依赖人工同步的
# release/app_version.txt（该文件仍由 bump-version.ps1 维护，供本地打包流程使用）。
COPY --from=apkver /tmp/app_version.txt /var/apk/app_version.txt
COPY --from=apkver /tmp/app_version_native.txt /var/apk/app_version_native.txt
# 数据库、聊天图片（/data/uploads/im）、图标缓存（/data/icons）都在 /data 下
ENV SN_HTTP_ADDR=:18480 \
    SN_DB_PATH=/data/stickynuo.db \
    SN_STATIC_DIR=/app/dist \
    SN_APK_FILE=/var/apk/stickykee-app.apk \
    SN_APK_VERSION_FILE=/var/apk/app_version.txt \
    SN_APK_FILE_NATIVE=/var/apk/stickykee-native.apk \
    SN_APK_VERSION_FILE_NATIVE=/var/apk/app_version_native.txt
VOLUME /data
EXPOSE 18480
USER sn
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s \
  CMD wget -q -O /dev/null http://127.0.0.1:18480/healthz || exit 1
ENTRYPOINT ["/app/stickynuo"]
