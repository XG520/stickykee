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
# 版本号取自原生客户端 app-android/version.json 的 versionName，
# 供 /api/v1/app/info 与 App 内更新检测比对。
FROM alpine:3.20 AS apkver
COPY app-android/version.json /tmp/native-version.json
RUN nv=$(sed -n 's/.*"versionName"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' /tmp/native-version.json | head -1) \
 && { [ -n "$nv" ] || { echo 'FATAL: 无法从 app-android/version.json 提取 versionName' >&2; exit 1; }; } \
 && printf '%s\n' "$nv" > /tmp/app_version.txt

# ---------- 运行层：单二进制 + 前端产物，数据统一落 /data 卷 ----------
FROM alpine:3.20
RUN apk add --no-cache ca-certificates tzdata \
 && addgroup -g 10001 sn && adduser -D -u 10001 -G sn sn
# 预建数据目录并授予 sn 用户：命名卷/匿名卷首次挂载时继承该目录属主，
# 否则卷目录为 root 所有，非 root 进程无法创建 SQLite 库，启动即失败。
RUN mkdir -p /data/release && chown -R sn:sn /data
WORKDIR /app
COPY --from=build /out/stickynuo ./stickynuo
COPY --from=web /web/dist ./dist
# 安卓原生客户端安装包打进镜像（/var/apk/，非挂载卷：随镜像更新自带最新 APK）：
# 设置页「系统信息」与 /api/v1/app/download 提供下载。由 scripts/build-native.sh 产出
# release/stickykee-native.apk；deploy.sh 在缺失时会落 0 字节占位，服务端对 0 字节
# 返回 404「APK 未随服务端发布」，不会提供坏包。
ARG APK_SRC=release/stickykee-native.apk
COPY ${APK_SRC} /var/apk/stickykee-native.apk
# APK 版本 sidecar：由上面 apkver 阶段在构建期从 app-android/version.json 自动生成，
# 后端 /api/v1/app/info 读它向客户端发布新版本号。
COPY --from=apkver /tmp/app_version.txt /var/apk/app_version.txt
# 数据库、聊天图片（/data/uploads/im）、图标缓存（/data/icons）都在 /data 下；
# 客户端热发布目录 /data/release：把新 APK 放进去即可被服务端自动扫描并通过版本号下发，
# 无需重建镜像或重启容器。
ENV SN_HTTP_ADDR=:18480 \
    SN_DB_PATH=/data/stickynuo.db \
    SN_STATIC_DIR=/app/dist \
    SN_RELEASE_DIR=/data/release \
    SN_APK_FILE=/var/apk/stickykee-native.apk \
    SN_APK_VERSION_FILE=/var/apk/app_version.txt
VOLUME /data
EXPOSE 18480
USER sn
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s \
  CMD wget -q -O /dev/null http://127.0.0.1:18480/healthz || exit 1
ENTRYPOINT ["/app/stickynuo"]
