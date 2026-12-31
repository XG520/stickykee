# 糯米 Sticky Kee

[![License](https://img.shields.io/badge/license-NonCommercial-orange.svg)](LICENSE)
[![Vue 3](https://img.shields.io/badge/Vue-3.x-42b883.svg)](https://vuejs.org/)
[![Go](https://img.shields.io/badge/Go-1.26+-00ADD8.svg)](https://go.dev/)
[![Android](https://img.shields.io/badge/Android-8.0+-3DDC84.svg)](https://developer.android.com/)

基于 Home Assistant 的智能家居客户端与家庭助手，提供 Web 端（Vue 3）与 Android 原生客户端（Kotlin + Jetpack Compose）：智能仪表盘、户型图、地图与足迹回放、消息与通话、日程黄历、记账与生活管理、数据分析、主题壁纸以及小米手环管理。项目仍处于开发测试阶段，自动化测试覆盖不完整，代码主要由 AI 生成，功能可能有缺失或错误，欢迎提交 Pull Request 或反馈问题。

## 功能特性

### 智能家居与仪表盘
- **Home Assistant 接入**：多实例管理、实体控制、场景与自动化、历史/统计/日志查询
- **仪表盘**：可视化拖拽搭建多层页面、预设卡片、数值调节（如风量/亮度）、图标组、遥控器卡片（支持状态灯绑定实体）、话费流量等业务卡片
- **布局共享**：Web 端与原生客户端共享仪表盘布局，按权限过滤实体
- **横竖屏独立布局**（原生）：横屏 / 竖屏各保存一套桌面，旋转自动切换
- **主题与个性化**：在线主题商店、主题工作室、本地/动态壁纸、天气主题（昼夜、雨雪、雷暴等场景）、天气卡片

### 插件与扩展
- **插件中心**：主题 / 卡片 / 功能三类插件统一打包为 zip，在「设置 → 插件中心」上传安装、启用停用、卸载，安装即生效，不改代码、不重编译 APK
- **功能插件**：清单声明能力即可工作——代发 HTTPS 请求、发送通知、调用服务端 AI、只读读取 HA 实体与实例；提供表单 / 列表 / 详情三类页面
- **权限与配置**：能力逐项确认后才授予，未声明的能力一律拒绝；插件配置（含 API 令牌）由服务端 AES-GCM 加密保存
- **定时任务**：按 1 分钟起的周期执行插件动作，结果可发布为 HA 传感器（`sensor.sdp_<插件>_<任务>`），网页与 APP 均可查看运行状态

### 地图与位置
- 人员与设备定位、在家/离家状态、范围圈、地图图层（标准/卫星/夜间、3D 建筑、路况）
- 基于 HA 设备定位历史的**足迹回放**：路径渐进绘制、头像沿轨迹移动、里程/时长/均速统计
- 路线规划与位置传感器上报

### 户型图
- **2D 绘制**：墙体、房间识别、门窗与家具摆放
- **3D 渲染**：实时预览、材质与光照调节
- **设备联动**：在户型图上查看并控制 HA 设备
- **导出**：图片或 PDF（户型图为实验性功能）

### 消息、通话与助手
- **即时消息**：文本、图片、语音消息，会话未读与历史消息
- **语音通话**：一对一及多人通话（≤6 人），来电悬浮通知与接听/挂断
- **智家助手**：集成 HA Assist，自然语言控制设备
- **通知中心**：系统通知、应用通知与消息提醒
- **应用层加密**：ECDH P-256 + HKDF-SHA256 + AES-256-GCM，保护聊天内容（公网部署仍必须前置 HTTPS）

### 生活、记账与日程
- **生活模块**：库存管理、购物清单、条码扫描与商品识别
- **记账**：账本明细、新增/编辑/删除流水、账户与分类管理、预算与计划、周期账单、自动记账、消费计算器、统计图表与报表
- **日程与黄历**：本地日程与 HA 日历事件双向同步（按事件管理，不把 HA 日历本身当作日程）、节假日与黄历月历详情、特殊日期
- **数据分析**：按配置实体动态生成传感器总览与趋势图表，支持保存为仪表盘卡片

### Android 原生客户端
- **桌面**：类小米桌面网格、图标组（文件夹）、图标/卡片混排、预设卡片、设备抽屉与远程控制
- **后台运行**：前台服务保活、开机自启动、断线重连、通知监听、来电/短信处理
- **传感器上报**：电池、充电、网络、Wi-Fi、屏幕、位置、环境光等，注册为 HA 设备与中文命名实体
- **扫码录入**：微信「扫一扫」样式条码识别
- **应用内更新**：检测服务端版本、下载 APK 并拉起系统安装器
- **小米手环**：绑定与多设备连接管理、按绑定型号分别适配 **小米手环 8 Pro / 9 Pro** 协议；在线表盘商店浏览/安装/切换/删除，支持本地 `.bin` 表盘导入与系统分享（解析文件头表盘 ID/名称）；支持 `.rpk` 快应用安装/查询/卸载；步数、卡路里、距离、心率、静息心率、站立、睡眠等活动数据同步并独立上报 HA 传感器（支持自定义更新频率）；通知同步与应用白名单、来电/短信通知独立开关、查找手机、手环天气同步、运动 GPS 定位辅助（协议回复开启请求并按约 1Hz 上报手机定位）、语音助手唤起、后台保持连接

## 技术栈

| 层级 | 技术 |
|------|------|
| 前端 | Vue 3 + Vite + Tailwind CSS + Three.js |
| 后端 | Go 1.26（chi + modernc SQLite，纯 Go 免 CGO） |
| 实时通信 | WebSocket |
| 移动端 | Kotlin + Jetpack Compose（Android 原生，minSdk 26 / Android 8.0） |
| 部署 | Docker / Docker Compose |

## 目录结构

```
stickykee/
├── app/                 # Vue 3 前端（vite，构建产物 dist/）
├── server/              # Go 后端（cmd/server 入口）
├── app-android/         # Android 原生客户端（Kotlin + Compose，版本见 version.json）
├── release/             # 原生 APK 构建产物（stickykee-native.apk 会打进镜像）
├── scripts/             # 发版、部署与版本号脚本
├── docs/                # 设计文档与使用手册
└── Dockerfile           # 前后端合一镜像（推荐部署方式）
```

## 快速开始

### 方式一：Docker 部署（推荐）

#### 首次部署（按顺序执行）

```bash
# 1. 部署前自检：检查 Docker、必需文件、.env、端口与 APK 产物，并给出修复建议
bash scripts/deploy.sh check

# 2. 一键部署：容器内编译原生 APK + 构建前后端镜像 + 启动 + 健康检查
bash scripts/deploy.sh update
```

部署完成后终端会输出本机/局域网访问地址与首次使用步骤。日常发版继续使用 `bash scripts/deploy.sh update`（详见 [打包指南](docs/打包指南.md)）。

#### 首次使用

1. 打开 `http://<主机IP>:18480`。首次访问尚无账号，登录页会自动切换为「创建管理员账号」，按页面引导创建（首个账号自动成为管理员）。
2. 登录后自动弹出「快速开始」配置向导：环境自检 → 添加 Home Assistant 地址 → 填写个人长期访问令牌 → 开始使用。可随时选择「稍后设置」，之后在「设置 → 重新打开首次配置向导」继续。
3. 个人令牌在 Home Assistant「个人资料 → 安全 → 长期访问令牌」中创建；保存后可在向导中点击「测试连接」确认 HA 名称与版本。
4. 登录页会实时显示后端连接状态；若提示「无法连接后端服务」，按页面排查清单检查服务端、端口与反向代理后点击「重试」。

#### 手动分步（主镜像构建前 `release/stickykee-native.apk` 必须存在，否则 `COPY` 失败）

```bash
# 1. 先出 APK（容器编译）
bash scripts/deploy.sh apk

# 2. 构建镜像
docker build -t stickykee:latest .

# 3. 运行容器
docker run -d --name stickykee \
  --network host \
  -v stickykee-data:/data \
  -e TZ=Asia/Shanghai \
  --restart unless-stopped \
  stickykee:latest
```

#### 首次部署常见问题

| 现象 | 排查与修复 |
|------|------------|
| `check` 提示 Docker 不可用 | 安装并启动 Docker；非 root 用户加入 `docker` 组后重新登录 |
| 登录页显示「无法连接后端服务」 | 执行 `bash scripts/deploy.sh status` / `logs`；确认访问地址与端口（默认 18480），反向代理需同时转发 `/api` 与 `/healthz` |
| 容器启动失败或健康检查异常 | `docker logs --tail 100 stickykee` 查看报错；确认 18480 未被占用、数据卷权限正常；`bash scripts/deploy.sh restart` 重试 |
| HA 使用自签名 HTTPS 连接失败 | 在「设置 → Home Assistant 连接」对应实例开启「忽略证书验证」 |
| 登录页无法进入注册模式 | 系统已有账号时注册自动关闭，直接使用已有账号登录；忘记密码可由管理员在「用户管理」重置 |

### 方式二：本地开发

```powershell
# 前端（vite dev server，/api 代理到 localhost:18480）
cd app
npm install          # 使用 npmmirror 国内源
npm run dev          # http://localhost:5173

# 后端（另开终端）
cd server
go run ./cmd/server    # 监听 :18480，默认数据库 data/stickykee.db
```

首次启动没有账号，打开页面按引导创建管理员账号；登录后自动弹出配置向导，按步骤添加 HA 地址与个人 Token（也可在「设置 → Home Assistant 连接」手动配置）。

## 详细文档

- [使用手册](docs/使用手册.md) - 基础功能与操作说明
- [原生客户端设计文档](docs/原生Android客户端设计文档.md) - 原生 APP 整体架构与页面
- [原生客户端UI现状与设计规范](docs/原生客户端UI现状与设计规范.md) - 桌面 / 主题 / 视觉口径基线
- [打包指南](docs/打包指南.md) - APK 打包、版本号与发版流程
- [更新日志](docs/更新日志.md) - 版本更新记录
- [路由架构说明](docs/路由架构说明.md) - 路由表、Web/APK 页面分支与回归清单
- [传感器开发规范](docs/传感器原生采集开发规范.md) - 原生传感器开发
- [主题系统开发规范](docs/主题系统开发规范.md) / [主题开发接入指南](docs/主题开发接入指南.md) - 主题包与主题开发
- [插件系统开发指南](docs/插件系统开发指南.md) - 插件包结构、清单字段、权限、功能页与定时任务
- [卡片设计器方案](docs/卡片设计器方案.md) / [卡片包集成开发规范](docs/卡片包集成开发规范.md) - 仪表盘卡片与卡片包
- [库存系统设计](docs/库存系统设计.md) - 库存与扫码功能
- [记账系统设计](docs/记账系统设计.md) - 记账模块设计
- [原生户型图页面设计](docs/原生户型图页面设计.md) - 户型图页面设计
- [耗电优化报告](docs/耗电优化报告.md) - 原生客户端与手环链路耗电优化记录

## 环境变量

| 变量 | 默认值 | 说明 |
|------|--------|------|
| `SN_HTTP_ADDR` | `:18480` | HTTP 监听地址 |
| `SN_DB_PATH` | `data/stickykee.db` | SQLite 数据库路径 |
| `SN_STATIC_DIR` | 空（不托管） | 设为前端 `dist/` 目录后由后端托管网页 |
| `SN_LOG_LEVEL` | `info` | 日志级别：debug / info / warn / error |
| `SN_TLS_SKIP_VERIFY` | `1` | 跳过 HA 自签证书校验 |
| `SN_ICON_CACHE_DIR` | `<数据库目录>/icons` | HA 实体图标缓存目录 |
| `SN_THEME_DIR` | 空 | 在线主题商店主题包根目录 |
| `SN_PLUGIN_DIR` | `data/plugins` | 插件中心安装根目录（索引 `plugins.json`、配置 `_config/`、各插件解压目录） |
| `SN_RELEASE_DIR` | 空（镜像内为 `/data/release`） | 客户端热发布目录，自动扫描其中符合原生包名的 APK 并按版本号下发 |
| `SN_APK_FILE` | 空 | 旧版回退 APK 路径（镜像内为 `/var/apk/stickykee-native.apk`） |
| `SN_APK_VERSION_FILE` | 空 | 旧版回退 APK 版本 sidecar 路径 |
| `APIZERO_API_KEY` | 空 | 可选，条码/商品识别服务 API Key（提升额度） |
| `TAOBAO_APP_KEY` / `TAOBAO_APP_SECRET` | 空 | 可选，淘宝开放平台应用密钥（条码查询） |
| `HA_DEFAULT_URL` / `HA_DEFAULT_TOKEN` | 空 | 首个 HA 实例的种子地址与令牌 |
| `TZ` | UTC | 时区，国内部署设 `Asia/Shanghai` |

## Android APK

### 服务端下载与热更新

应用内「设置 → 关于 → 应用更新」与网页面板均可检测并下载原生 APK：

- 服务端优先扫描 `SN_RELEASE_DIR`（容器默认 `/data/release`），解析 APK 的包名、版本名与版本码，只发布包名为 `cn.stickykee.nativeapp` 的原生客户端；没有可用包时回退到 `SN_APK_FILE` / `SN_APK_VERSION_FILE`。
- **热发布**：构建出新 APK 后，只需复制到容器的 `/data/release`（例如 `docker cp StickKee-Native-x.y.z.apk stickykee:/data/release/`），无需重建镜像，客户端即可检测到新版本并更新。
- `/api/v1/app/info` 返回最新版本信息，`/api/v1/app/download` 返回 APK；接口与前端下载均禁用缓存，避免拿到旧包。

### 自行打包

推荐：部署机上一条命令（容器内完成原生 Gradle 构建 → 签名）：

```bash
# 仓库根目录，需已装 Docker；APK 由 Docker 构建容器现场编译
# （工具链：JDK17 + Android SDK，gradle 走国内镜像）
bash scripts/deploy.sh apk
# 产物：release/stickykee-native.apk（已签名，可直接安装）
```

前置：打包机需放置发布签名配置 `app-android/keystore/keystore.properties`；原生客户端版本在
`app-android/version.json`（`versionCode` / `versionName`）单独维护，前端与后端版本由
`scripts/bump-version.ps1` 同步。

若确需本机手工打包（需 JDK 17 + Android SDK）：

```powershell
cd app-android
$env:JAVA_HOME = "C:\path\to\jdk-17"
.\gradlew.bat assembleDebug
```

详见 [打包指南](docs/打包指南.md)。

## 安全与加密

聊天数据采用**应用层加密**（可在 TLS 之外再加一层，保护聊天内容本身）：

- **密钥协商**：ECDH P-256，临时密钥每次握手轮换
- **密钥派生**：HKDF-SHA256
- **消息加密**：AES-256-GCM，带完整性校验
- **加密范围**：文本消息、会话列表、历史消息

## 反向代理（可选）

公网部署建议前置 nginx/caddy 做 HTTPS 终结：

```nginx
location /api/v1/ws {
    proxy_pass http://127.0.0.1:18480;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    # 后端按 Origin 与 Host/X-Forwarded-Host 校验同源（审计 S-06）：
    # 必须把对外域名透传给后端，否则浏览器 Origin 与上游 Host 不一致，
    # WebSocket 升级会被 403 拒绝，实时推送/语音通话全断。
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-Host $host;
    proxy_read_timeout 3600s;
}
location / {
    proxy_pass http://127.0.0.1:18480;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-Host $host;
}
```

## 常见问题

- **端口占用**：`bind: Only one usage of each socket address` 表示 18480 已被旧实例占用，先停掉旧进程再启动
- **数据库锁**：同一 `SN_DB_PATH` 不要被多个后端实例同时使用
- **镜像源**：项目默认配置国内源（npm npmmirror、Go goproxy.cn、Gradle 阿里云/腾讯云），无需额外设置
- **热发布 APK 不生效**：确认 APK 包名为 `cn.stickykee.nativeapp`、版本号高于当前版本，且已放入 `SN_RELEASE_DIR`；服务端会自动选择版本码最高的有效原生包
- **Docker 部署下插件重装后丢失**：镜像未设置 `SN_PLUGIN_DIR`，插件默认装在容器内 `/app/data/plugins`（不在 `/data` 卷里）。需要持久化时给运行命令加 `-e SN_PLUGIN_DIR=/data/plugins`（`scripts/deploy.sh` 目前只透传 `TZ` 与 `SN_LOG_LEVEL`，其余变量需自行在 `deploy_container` 参数中追加）

## 贡献指南

欢迎提交 Issue 和 Pull Request！

1. Fork 本仓库
2. 创建特性分支 (`git checkout -b feature/AmazingFeature`)
3. 提交改动 (`git commit -m 'Add some AmazingFeature'`)
4. 推送到分支 (`git push origin feature/AmazingFeature`)
5. 创建 Pull Request

## 许可证

本项目以 [PolyForm Noncommercial 1.0.0](LICENSE) 许可证发布：**允许个人非商业使用、修改与再分发，禁止任何商业用途**；商业使用需获得作者书面授权。请保留版权与许可声明。

- **作者 / GitHub**：[XG520](https://github.com/XG520)
- **版权**：Copyright (c) 2026 XG520
- **商业授权**：如需商用请联系作者

## 第三方资源

- **3D 家具模型**（`app/public/models/furniture/`）：来自 [Sweet Home 3D 免费模型库](https://www.sweethome3d.com/free-3d-models/)，作者署名嵌入各 `.obj`/`.mtl` 头部；许可条件为 **Free Art License 或 CC-BY 3.0 二选一**（可免费商用，须保留作者署名）
- **图标字体**：Material Symbols、Material Design Icons（Apache-2.0）
- **前端框架**：Vue 3（MIT）、Vite（MIT）、Tailwind CSS（MIT）
- **3D 引擎**：Three.js（MIT）
- **后端框架**：chi（MIT）、modernc.org/sqlite（BSD-3-Clause）、lunar-go（MIT）
- **地图与定位**：高德地图 Android SDK（以官方许可条款为准）

## 致谢

- [Home Assistant](https://www.home-assistant.io/) - 智能家居平台
- [Sweet Home 3D](https://www.sweethome3d.com/) - 3D 模型库
- [Vue.js](https://vuejs.org/) - 渐进式前端框架
- [Go](https://go.dev/) - 高效后端语言