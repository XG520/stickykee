#!/usr/bin/env bash
# ============================================================================
# Sticky Kee / 糯米 —— 服务器部署脚本（Docker：容器编译原生 APK + 单镜像发布）
#
# 用法（在部署目录 = git 仓库根 下执行）：
#   bash scripts/deploy.sh                # 默认 = update 全流程发版：
#                                         #   git pull → 容器编译原生 APK → build 主镜像 → 重启 → prune
#   bash scripts/deploy.sh update         # 同上（显式）
#   bash scripts/deploy.sh apk            # 只编译原生 APK（git pull + 容器编译），不动主容器
#   bash scripts/deploy.sh frontend       # 只重建主镜像并重启（复用已有 APK，不 pull、不编译 APK）
#   bash scripts/deploy.sh backend        # 同 frontend（前后端烘焙在同一镜像里）
#   bash scripts/deploy.sh build          # 只构建主镜像，不重启
#   bash scripts/deploy.sh restart        # 不构建，按当前 .env 重新部署；
#                                         #   并把 release/ 里的 APK 注入容器（发布新包）
#   bash scripts/deploy.sh status         # 容器状态 + /healthz + 内置版本
#   bash scripts/deploy.sh check          # 部署环境自检（Docker/文件/.env/APK/端口），给出修复建议
#   bash scripts/deploy.sh logs [-f]      # 查看日志（-f 跟随）
#   bash scripts/deploy.sh prune          # 清理悬挂镜像与构建缓存
#   bash scripts/deploy.sh stop           # 停止并移除容器（数据卷保留）
#
# 可选参数（与子命令自由组合）：
#   --no-apk          update 时跳过 APK 编译（复用 release/ 里已有 APK；前端/后端-only 发版）
#   --clean           构建完成后清理工作区临时物（默认保留 app/dist 等以加速下次构建；
#                     Docker 构建缓存卷 stickykee-native-cache 始终保留）
#   --skip-git        跳过 git pull（用工作区当前代码）
#   --rebuild-builder 强制重建原生 APK 构建镜像（工具链升级、换源时用）
#   --no-prune        跳过收尾的镜像清理
#   -h | --help       显示帮助
#
# 发版链路（日常只需一条命令）：
#   1. 本地发版机：scripts\bump-version.ps1 <新版本>（前端与后端版本号一致）；
#      原生客户端版本在 app-android/version.json 单独维护
#   2. git push
#   3. 部署机：bash scripts/deploy.sh update
#      （原生 APK 由 Docker 构建容器现场编译：Dockerfile.native-builder = JDK17 + Android SDK
#       + Gradle，gradle 走国内镜像；产物 release/stickykee-native.apk 打进主镜像，
#       经 /api/v1/app/download 下发、App 内更新检测比对版本号）
#
# 配置：scripts/.env（cp .env.example .env 按需修改）——只含通用部署项；
#       HA 地址、API key 等业务密钥在应用启动后的「系统配置」里填，不进 Docker。
# ============================================================================

# ERR trap：任何命令失败立即报出退出码与行号，避免 set -e 静默中止（日志突然断掉）
set -Eeuo pipefail
trap 'err "命令失败（退出码 $?，第 $LINENO 行）：$BASH_COMMAND"' ERR

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
ENV_FILE="$SCRIPT_DIR/.env"
APK_OUT="$ROOT/release/stickykee-native.apk"

NO_APK=0
NO_PRUNE=0
CLEAN=0          # 默认保留临时文件；--clean 时才清理
SKIP_GIT=0
REBUILD_BUILDER=0
LOG_FOLLOW=0
CMD="update"

usage() {
  awk 'NR>1 { if ($0 ~ /^# ?/) { sub(/^# ?/, ""); print; next } else exit }' "$0"
}

# ---------- 解析命令行（子命令与参数可自由穿插） ----------
for a in "$@"; do
  case "$a" in
    update|frontend|backend|apk|build|restart|status|check|doctor|logs|prune|stop) CMD="$a" ;;
    --no-apk)          NO_APK=1 ;;
    --clean)           CLEAN=1 ;;
    --skip-git)        SKIP_GIT=1 ;;
    --rebuild-builder) REBUILD_BUILDER=1 ;;
    --no-prune)        NO_PRUNE=1 ;;
    -f)                LOG_FOLLOW=1 ;;
    -h|--help)         usage; exit 0 ;;
    *) echo "未知参数：$a" >&2; echo; usage; exit 2 ;;
  esac
done

log()  { printf '\n\033[1;36m== %s ==\033[0m\n' "$*"; }
warn() { printf '\033[1;33m[WARN] %s\033[0m\n' "$*"; }
err()  { printf '\033[1;31m[FAIL] %s\033[0m\n' "$*" >&2; }

# ---------- 读取 .env（KEY=VALUE；跳过空行/注释；去 CRLF 与包裹引号） ----------
declare -a ENV_K=() ENV_V=()
get() { # get KEY [DEFAULT]
  local k="$1" def="${2:-}" found="" i
  for i in "${!ENV_K[@]}"; do
    [[ "${ENV_K[$i]}" == "$k" ]] && found="${ENV_V[$i]}"
  done
  printf '%s' "${found:-$def}"
}

load_env() {
  if [[ ! -f "$ENV_FILE" ]]; then
    [[ "${QUIET_ENV_WARN:-0}" == "1" ]] || warn "未找到 $ENV_FILE —— 使用内置默认（stickykee / 18480 / stickykee-data:/data / TZ=Asia/Shanghai）"
  else
    log "加载配置：$ENV_FILE"
    local line k v
    while IFS= read -r line || [[ -n "$line" ]]; do
      line="${line%$'\r'}"
      [[ -z "$line" || "$line" == \#* ]] && continue
      if [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
        k="${BASH_REMATCH[1]}"; v="${BASH_REMATCH[2]}"
        if [[ "$v" == \"*\" && ${#v} -ge 2 ]]; then v="${v:1:${#v}-2}"; fi
        if [[ "$v" == \'*\' && ${#v} -ge 2 ]]; then v="${v:1:${#v}-2}"; fi
        ENV_K+=("$k"); ENV_V+=("$v")
        printf '  %s=%s\n' "$k" "$v"
      else
        warn ".env 解析失败（忽略）：$line"
      fi
    done < "$ENV_FILE"
  fi
  CONTAINER="$(get CONTAINER stickykee)"
  IMAGE="$(get IMAGE stickykee:latest)"
  NATIVE_BUILDER="$(get NATIVE_BUILDER stickykee-native-builder:latest)"
  VOLUME="$(get VOLUME stickykee-data:/data)"
  RESTART="$(get RESTART unless-stopped)"
  TZ="$(get TZ Asia/Shanghai)"
}

# ---------- 预检 ----------
precheck() {
  if ! command -v docker >/dev/null 2>&1; then
    err "未找到 docker 命令"
    echo "  修复：请先安装 Docker（https://docs.docker.com/engine/install/），确认 docker --version 可用后重试" >&2
    exit 1
  fi
  if ! docker info >/dev/null 2>&1; then
    err "Docker 服务未运行，或当前用户没有访问权限"
    echo "  修复：启动 Docker 服务（systemctl start docker）；非 root 用户请加入 docker 组后重新登录" >&2
    exit 1
  fi
  [[ -f "$ROOT/Dockerfile" ]] || { err "找不到 $ROOT/Dockerfile，请在仓库根目录执行"; echo "  修复：cd 到仓库根目录后重新执行，或确认部署包完整" >&2; exit 1; }
  [[ -f "$ROOT/Dockerfile.native-builder" ]] || { err "找不到 $ROOT/Dockerfile.native-builder"; echo "  修复：确认已完整拉取仓库（git pull 或重新解压部署包）" >&2; exit 1; }
  [[ -d "$ROOT/app-android" ]] || { err "找不到 $ROOT/app-android（原生客户端源码）"; echo "  修复：确认已完整拉取仓库（git pull 或重新解压部署包）" >&2; exit 1; }
  if [[ ! -f "$ROOT/app/package.json" || ! -f "$ROOT/server/go.mod" ]]; then
    err "缺少前后端源码（app/ 或 server/）"
    echo "  修复：确认已完整拉取仓库后重试" >&2
    exit 1
  fi
}

# 获取宿主机可访问 IP（失败时回退占位符，仅用于展示访问地址）
host_ip() {
  local ip=""
  if command -v hostname >/dev/null 2>&1; then
    ip="$(hostname -I 2>/dev/null | awk '{for(i=1;i<=NF;i++) if ($i !~ /^127\./ && $i ~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$/) {print $i; exit}}' || true)"
  fi
  if [[ -z "$ip" ]] && command -v ip >/dev/null 2>&1; then
    ip="$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if ($i=="src") {print $(i+1); exit}}' || true)"
  fi
  printf '%s' "${ip:-<主机IP>}"
}

run_git_pull() {
  if [[ "$SKIP_GIT" -eq 1 ]]; then
    warn "--skip-git：跳过 git pull"
    return 0
  fi
  if ! command -v git >/dev/null 2>&1; then
    err "未找到 git 命令，无法执行 git pull"
    echo "  修复：安装 git，或使用 --skip-git 以当前代码部署" >&2
    exit 1
  fi
  if [[ ! -d "$ROOT/.git" ]]; then
    err "当前目录不是 git 仓库，无法执行 git pull：$ROOT"
    echo "  修复：使用 git clone 获取完整仓库；或改用 bash scripts/deploy.sh update --skip-git 以当前代码部署" >&2
    exit 1
  fi
  log "git pull"
  git -C "$ROOT" pull
}

# ---------- 原生 APK 容器编译 ----------
ensure_native_builder() {
  if [[ "$REBUILD_BUILDER" -eq 0 ]] && docker image inspect "$NATIVE_BUILDER" >/dev/null 2>&1; then return 0; fi
  local -a build_args=( -f "$ROOT/Dockerfile.native-builder" -t "$NATIVE_BUILDER" )
  local base; base="$(get BUILDER_BASE ubuntu:22.04)"
  if [[ "$base" != "ubuntu:22.04" ]]; then
    build_args+=( --build-arg "BUILDER_BASE=$base" )
    log "base image 覆盖：$base（国内拉不到 docker.io 时用）"
  fi
  log "构建原生构建镜像 $NATIVE_BUILDER（JDK17 + Android SDK + Gradle8.11.1）"
  docker build "${build_args[@]}" "$ROOT"
}

apk_build() {
  local cache_vol="stickykee-native-cache"
  ensure_native_builder
  log "容器内编译原生 APK（$NATIVE_BUILDER）"
  docker volume inspect "$cache_vol" >/dev/null 2>&1 || docker volume create "$cache_vol" >/dev/null
  local amap_key; amap_key="$(get AMAP_KEY "")"
  docker run --rm \
    -v "$ROOT:/src" \
    -v "$cache_vol:/opt/gradle-home" \
    -e GRADLE_USER_HOME=/opt/gradle-home \
    -e AMAP_KEY="$amap_key" \
    "$NATIVE_BUILDER"
  [[ -s "$APK_OUT" ]] || { err "原生 APK 产物缺失：$APK_OUT"; exit 1; }
  log "原生 APK 就绪：$APK_OUT（$(du -h "$APK_OUT" | cut -f1)）"
}

# 复用已有 APK（frontend/backend/build 路径；主 Dockerfile 的 COPY 要求文件必须存在）
require_apk() {
  [[ -s "$APK_OUT" ]] || {
    err "缺少 $APK_OUT —— 主镜像构建必需"
    echo "  先执行：bash $0 apk      # 容器内编译原生 APK（不重启容器）"
    echo "  或    ：bash $0 update   # 全流程（含 APK 编译 + 重启）"
    exit 1
  }
  log "复用已有 APK：$APK_OUT"
}

# 清理容器构建产生的工作区中间物（不碰 release/ 产物与 stickykee-native-cache 缓存卷）
cleanup_temp() {
  [[ "$CLEAN" -eq 0 ]] && { log "默认保留临时文件（加 --clean 才清理）"; return 0; }
  log "清理工作区临时文件（--clean）"
  local d removed=0
  for d in app/dist \
           app-android/.gradle app-android/build app-android/app/build app-android/common/build; do
    if [[ -e "$ROOT/$d" ]]; then rm -rf "$ROOT/$d" && removed=$((removed + 1)); fi
  done
  [[ "$removed" -gt 0 ]] && log "已清理 $removed 个目录（release/ 产物与原生构建缓存卷保留）" \
                        || log "无临时文件需要清理"
}

# Dockerfile 以固定路径 COPY 烘焙 APK；缺失时落 0 字节占位：服务端对 0 字节返回 404
# 「未随服务端发布」，不会发出坏包。
ensure_apk_placeholders() {
  mkdir -p "$ROOT/release"
  if [[ ! -e "$APK_OUT" ]]; then
    : > "$APK_OUT"
    warn "占位：release/$(basename "$APK_OUT") 不存在，已落 0 字节占位（下载口将返回 404）"
  fi
}

# ---------- 主镜像构建与部署 ----------
build_main() {
  log "构建主镜像 $IMAGE"
  ensure_apk_placeholders
  docker build -t "$IMAGE" "$ROOT"
  docker images "$IMAGE" --format '  {{.Repository}}:{{.Tag}}  {{.Size}}  {{.CreatedSince}}'
}

# 把 release/ 下编译好的 APK（及版本 sidecar）注入容器，覆盖镜像内烘焙的旧包。
# 目的：restart / build 这类复用镜像的路径也能发布新 APK，无需重建镜像。
# 新客户端优先落入容器 /data/release（与 SN_RELEASE_DIR 一致，服务端自动扫描版本号），
# 同时覆盖旧路径 /var/apk 以兼容未升级服务端的回退逻辑。
inject_apk() {
  local src="$APK_OUT" dst="/var/apk/stickykee-native.apk" \
        rdir="/data/release" rdst="/data/release/stickykee-native.apk" \
        vfile="$ROOT/release/app_version.txt" vdst="/var/apk/app_version.txt"
  if [[ ! -s "$src" ]]; then
    warn "未找到 $src，容器沿用镜像内置 APK"
    return 0
  fi
  # 无 sidecar 时按 version.json 现算，保证 /app/info 的 version 准确
  if [[ ! -s "$vfile" ]]; then
    local nv
    nv="$(sed -n 's/.*"versionName"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$ROOT/app-android/version.json" | head -1)"
    if [[ -n "$nv" ]]; then mkdir -p "$ROOT/release"; printf '%s\n' "$nv" > "$vfile"; fi
  fi
  # docker cp 以 root 属主落地并保留源文件权限位；必须保证容器用户（sn, 10001）可读，
  # 否则 /app/info 能 stat 到（提示有更新）而 /app/download 打开文件失败（403）。
  chmod 644 "$src" 2>/dev/null || true
  docker exec "$CONTAINER" mkdir -p "$rdir" >/dev/null 2>&1 || true
  docker cp "$src" "$CONTAINER:$rdst"
  docker cp "$src" "$CONTAINER:$dst"
  if [[ -s "$vfile" ]]; then
    chmod 644 "$vfile" 2>/dev/null || true
    docker cp "$vfile" "$CONTAINER:$vdst"
  fi
  log "已注入 APK：$src（$(du -h "$src" | cut -f1)）→ $rdst"
}

deploy_container() {
  # host 网络：容器复用宿主机网络栈（不再做端口映射）。
  # 桥接网络下 HA 看到的来源是 172.x 容器网段，开启「仅限本地访问」的 HA 用户会被
  # 判定为非本地而统一 401；host 模式下源地址就是宿主机内网 IP，与 HA 同网段。
  local args=(--restart "$RESTART" --network host -v "$VOLUME" -e "TZ=$TZ")
  local v
  v="$(get SN_LOG_LEVEL "")"
  [[ -n "$v" ]] && args+=(-e "SN_LOG_LEVEL=$v")
  args+=("$IMAGE")

  log "部署容器 $CONTAINER（host 网络，直接占用宿主机 18480）"
  # 先用 docker create 校验参数与镜像（不绑定端口、不影响旧容器），
  # 校验通过才替换旧容器——避免「先删后建」在 run 失败时造成服务中断。
  local new="${CONTAINER}-new" cid
  docker rm -f "$new" >/dev/null 2>&1 || true
  if ! cid="$(docker create --name "$new" "${args[@]}")"; then
    err "新容器创建失败（参数或镜像异常），旧容器保持运行"
    return 1
  fi
  docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
  docker rename "$new" "$CONTAINER"
  docker start "$CONTAINER" >/dev/null
  # 启动后再注入：既保证 /data 卷已挂载，也便于在既有数据卷里创建 /data/release
  inject_apk
}

health_fix_tips() {
  local port; port="$(get PORT 18480)"
  echo "  常见原因与修复建议："
  echo "  1) 端口被占用：确认宿主机 ${port} 未被其它进程占用（ss -ltnp | grep \":${port}\"）"
  echo "  2) 启动参数/数据卷权限：docker logs --tail 100 $CONTAINER 查看报错；/data 卷属主应为容器用户 sn(10001)"
  echo "  3) 查看容器与访问状态：bash $0 status；必要时用 bash $0 restart 重新部署"
  echo "  4) 首次部署若拉取基础镜像失败：配置 Docker 镜像加速后重试"
}

wait_health() {
  local i st
  log "等待容器健康检查（每 10 秒探测一次，最多 3 次）"
  for i in 1 2 3; do
    sleep 10
    st="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$CONTAINER" 2>/dev/null || echo missing)"
    case "$st" in
      healthy)  log "容器健康 ✔"; return 0 ;;
      running|starting) echo "  第 $i/3 次探测：$st（继续等待…）" ;;
      *) err "容器状态异常：$st，最近日志："; docker logs --tail 30 "$CONTAINER" >&2 || true; health_fix_tips; return 1 ;;
    esac
  done
  st="$(docker inspect --format '{{.State.Status}}' "$CONTAINER" 2>/dev/null || echo missing)"
  [[ "$st" == running ]] && { log "容器已运行（health 评估中），稍后 bash $0 status 确认"; return 0; }
  err "容器未运行（状态：$st），最近日志："; docker logs --tail 30 "$CONTAINER" >&2 || true; health_fix_tips; return 1
}

prune_images() {
  [[ "$NO_PRUNE" -eq 1 ]] || return 0
  log "清理悬挂镜像与构建缓存"
  docker image prune -af >/dev/null 2>&1 || true
  docker builder prune -f >/dev/null 2>&1 || true
}

status() {
  load_env
  log "容器状态"
  docker ps -a --filter "name=$CONTAINER" --format '  {{.Names}}  {{.Status}}  {{.Size}}' 2>/dev/null || true
  log "健康检查"
  local body
  body="$(curl -fsS "http://127.0.0.1:$(get PORT 18480)/healthz" 2>/dev/null || echo '（无法访问 /healthz，容器可能未运行）')"
  echo "  $body"
  log "内置版本"
  echo "  release/app_version.txt：$(cat "$ROOT/release/app_version.txt" 2>/dev/null || echo 缺失)"
  echo "  release/stickykee-native.apk：$( [[ -s "$APK_OUT" ]] && echo "存在（$(du -h "$APK_OUT" | cut -f1)）" || echo 缺失 )"
}

# ---------- 部署环境自检（首次部署前使用） ----------
cmd_check() {
  log "部署环境自检（首次部署前建议先执行）"
  QUIET_ENV_WARN=1 load_env
  local fail=0 port state f d

  # 1) Docker
  if ! command -v docker >/dev/null 2>&1; then
    err "未安装 docker"
    echo "  修复：安装 Docker 后重试（https://docs.docker.com/engine/install/）"
    fail=1
  elif ! docker info >/dev/null 2>&1; then
    err "Docker 服务未运行或当前用户无权限"
    echo "  修复：启动 Docker 服务（systemctl start docker），或将当前用户加入 docker 组后重新登录"
    fail=1
  else
    echo "  [OK]   Docker 可用（$(docker --version 2>/dev/null | cut -d, -f1)）"
  fi

  # 2) 必需文件与目录
  for f in Dockerfile Dockerfile.native-builder app/package.json server/go.mod app-android/version.json; do
    if [[ -f "$ROOT/$f" ]]; then
      echo "  [OK]   文件 $f"
    else
      err "缺少文件 $ROOT/$f"
      echo "  修复：确认在仓库根目录执行，并已完整拉取代码（git pull / 重新解压部署包）"
      fail=1
    fi
  done
  for d in app server app-android; do
    if [[ ! -d "$ROOT/$d" ]]; then
      err "缺少目录 $ROOT/$d"
      echo "  修复：确认已完整拉取代码"
      fail=1
    fi
  done

  # 3) .env
  if [[ -f "$ENV_FILE" ]]; then
    echo "  [OK]   配置文件 scripts/.env"
  else
    warn "未找到 scripts/.env，将使用内置默认值（容器 $CONTAINER / 镜像 $IMAGE / 卷 $VOLUME）"
    echo "  可选：cp scripts/.env.example scripts/.env 后按服务器实际情况修改"
  fi

  # 4) 原生 APK 产物
  if [[ -s "$APK_OUT" ]]; then
    echo "  [OK]   原生 APK 已就绪（$(du -h "$APK_OUT" | cut -f1)）"
  else
    warn "尚未编译原生 APK（release/stickykee-native.apk）"
    echo "  说明：bash scripts/deploy.sh update 会在容器内自动编译；若只执行 build/frontend，请先执行 bash scripts/deploy.sh apk"
  fi

  # 5) 端口占用（host 网络模式直接占用 PORT，默认 18480）
  port="$(get PORT 18480)"
  if command -v ss >/dev/null 2>&1 || command -v netstat >/dev/null 2>&1; then
    local listen=""
    if command -v ss >/dev/null 2>&1; then
      listen="$(ss -ltn 2>/dev/null | awk '{print $4}' || true)"
    else
      listen="$(netstat -ltn 2>/dev/null | awk 'NR>2 {print $4}' || true)"
    fi
    if printf '%s\n' "$listen" | grep -Eq "[:.]${port}$"; then
      if command -v docker >/dev/null 2>&1 && docker ps --format '{{.Names}}' 2>/dev/null | grep -qx "$CONTAINER"; then
        echo "  [OK]   端口 ${port} 由现有容器 $CONTAINER 占用（部署时会平滑替换）"
      else
        warn "端口 ${port} 已被其它进程占用"
        echo "  修复：停止占用进程（ss -ltnp | grep \":${port}\"），或在 scripts/.env 调整 PORT 并同步反向代理"
        fail=1
      fi
    else
      echo "  [OK]   端口 ${port} 空闲"
    fi
  else
    echo "  [--]   未找到 ss/netstat，跳过端口 ${port} 占用检查"
  fi

  # 6) 现有容器
  if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
    state="$(docker inspect --format '{{.State.Status}}{{if .State.Health}}/{{.State.Health.Status}}{{end}}' "$CONTAINER" 2>/dev/null || true)"
    if [[ -n "$state" ]]; then
      echo "  [OK]   已存在容器 $CONTAINER（状态：$state）"
    else
      echo "  [--]   尚未创建容器 $CONTAINER（首次部署将自动创建）"
    fi
  fi

  echo
  if [[ "$fail" -ne 0 ]]; then
    err "自检未通过：请按上方「修复」提示处理后重新执行 bash scripts/deploy.sh check"
    exit 1
  fi
  log "自检通过，可以开始部署"
  echo "  首次部署：  bash scripts/deploy.sh update   # 容器内编译 APK + 构建主镜像 + 启动"
  echo "  部署后确认：bash scripts/deploy.sh status   # 查看容器健康与内置版本"
  echo "  后续维护：  bash scripts/deploy.sh logs [-f] / restart / stop / prune"
}

print_access_info() {
  local port ip
  port="$(get PORT 18480)"
  ip="$(host_ip)"
  log "访问地址"
  echo "  本机访问：  http://127.0.0.1:${port}"
  echo "  局域网访问：http://${ip}:${port}"
  log "首次使用步骤"
  echo "  1) 打开上方地址，首次访问会自动进入「创建管理员账号」"
  echo "  2) 登录后按页面引导添加 Home Assistant 地址"
  echo "  3) 在 HA「个人资料 → 安全」创建长期访问令牌并保存，然后测试连接"
  echo "  提示：如修改了 scripts/.env 的 PORT，请同步调整镜像内 SN_HTTP_ADDR 与反向代理（默认 18480）"
}

cmd_logs() { load_env; if [[ "$LOG_FOLLOW" -eq 1 ]]; then docker logs -f --tail 50 "$CONTAINER"; else docker logs --tail 80 "$CONTAINER"; fi; }
cmd_stop() { load_env; docker stop "$CONTAINER" && docker rm "$CONTAINER"; log "已停止并移除 $CONTAINER（数据卷保留）"; }

# ---------- 主流程 ----------
case "$CMD" in
  update)
    precheck; load_env
    run_git_pull
    if [[ "$NO_APK" -eq 1 ]]; then require_apk; else apk_build; fi
    build_main; deploy_container; wait_health; cleanup_temp; prune_images ;;
  apk)
    precheck; load_env
    run_git_pull
    apk_build; cleanup_temp ;;
  frontend|backend)
    precheck; load_env
    require_apk
    build_main; deploy_container; wait_health; cleanup_temp; prune_images ;;
  build)
    precheck; load_env
    require_apk
    build_main; cleanup_temp ;;
  restart)
    load_env; deploy_container; wait_health ;;
  status)  status ;;
  check|doctor) cmd_check ;;
  logs)    cmd_logs ;;
  prune)   prune_images ;;
  stop)    cmd_stop ;;
esac

case "$CMD" in
  update|frontend|backend|restart)
    log "完成"
    print_access_info ;;
  apk)
    log "完成。原生 APK 已就绪：$APK_OUT"
    echo "  下一步：bash scripts/deploy.sh update（全流程）或 bash scripts/deploy.sh frontend（复用现有 APK 重建主镜像并重启）" ;;
  build)
    log "完成。主镜像已构建：$IMAGE"
    echo "  下一步：bash scripts/deploy.sh restart 使新镜像生效并检查健康状态" ;;
  prune|stop)
    log "完成" ;;
esac
