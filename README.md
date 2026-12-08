# DNSGuard

一个开源的 Android 局域网 DNS 去广告服务器：**一台闲置安卓手机，就能给全屋设备做 DNS 过滤和国内外分流。**

- 引擎基于 [`AdguardTeam/dnsproxy`](https://github.com/AdguardTeam/dnsproxy)（Apache-2.0），通过 `gomobile bind` 编成 AAR 嵌入 APK，**不依赖任何外部二进制、不依赖 Magisk 模块**。
- 过滤、分流、统计为本项目自研；UI 为 Kotlin + Jetpack Compose（Material 3）。
- 双模式：**VPN 模式**（免 root，仅本机）与 **ROOT 模式**（可服务整个局域网）。

> **状态：v1.0.15。** DNS 引擎与 Agent API 真机验证通过（Go 单测全绿、覆盖安装不丢数据、优酷实测拦截广告 SDK 域名）；开屏跳过为实验性功能，MIUI 上未验证通过，不作为承诺能力。详见 [docs/VERIFICATION.md](docs/VERIFICATION.md)。

## 为什么不是又一个 AdGuard Home 套壳

| | 常见做法 | DNSGuard |
|---|---|---|
| 引擎形态 | 下载 AdGuard Home 二进制再 exec | Go 库编进 APK，无 W^X / 执行限制问题 |
| 许可证 | AdGuard Home 是 GPL-3.0 | 同样是 **GPL-3.0-or-later**：衍生/二次开发必须开源（copyleft），防止闭源套壳 |
| 国内外分流 | 再叠一个 ChinaDNS-NG 进程 | 用 dnsproxy 的 `CustomUpstreamConfig` 按请求切换上游组，各组独立缓存 |
| root 用途 | root 跑引擎 + 改防火墙 | **root 只改 nftables**，引擎跑在普通 App 进程 |

## 功能

- 规则过滤：hosts 格式、`||domain^`、`@@` 白名单、`$important`；后缀树匹配，命中域名及其全部子域，且不会误伤形似域名。
- 拦截默认返回 **NXDOMAIN**（让 App 立刻放弃重试），可选 `zero`（0.0.0.0 / ::）。
- 国内外双上游分流：国外列表优先，其次国内列表，未命中走默认组；支持 DoH / DoT / DoQ / DNSCrypt 上游。
- 实时查询日志、拦截计数、缓存命中、客户端排行。
- 规则与分流列表订阅下载。
- 共存顾问：检测已装代理应用，生成可直接粘贴的 FlClash / mihomo / 代理模块 / OpenWrt 配置。
- 前台服务 + 开机自启 + 15 秒看门狗。

## 环境要求

| 组件 | 版本 |
|---|---|
| JDK | 21（AGP 9 最低 17） |
| Gradle | 9.9.3 |
| Android Gradle Plugin | 9.5.3 |
| Kotlin | 2.5.0（AGP 9 内置 Kotlin，未应用 `kotlin-android` 插件） |
| Compose BOM | 2026.12.00 |
| compileSdk / targetSdk | 37（minor 2）/ 37 |
| minSdk | 26 |
| Go | 1.27.4 |
| Android NDK | 28.2.13676358 |
| dnsproxy | v0.86.0 |

## 构建

```bash
# 1) 生成引擎 AAR（需要 Android SDK + NDK）
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
./scripts/build-engine.sh

# 2) 构建 APK
./gradlew :app:assembleDebug

# 3) 跑测试
(cd engine-go && go test ./...)
./gradlew :app:testDebugUnitTest
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

> **fork 后必做：** Go module 路径当前是占位的 `github.com/symi-daguo/dnsguard-android/engine-go`。
> 运行 `./scripts/rename-module.sh <你的GitHub用户名>` 一键改成你自己的仓库路径，
> 并按需修改 `applicationId` / `namespace`。

详见 [docs/BUILD.md](docs/BUILD.md)。

## 使用

### VPN 模式（免 root，仅本机）
启动后授予 VPN 权限即可。TUN 只路由虚拟 DNS 地址，普通流量不进隧道。
**必须关闭系统「私人 DNS」**，否则 DoT 会绕过过滤。

### ROOT 模式（可服务局域网）
1. 设备已 root（Magisk / KernelSU / APatch 均可，本项目不需要刷任何模块）。
2. 在设置里打开 ROOT 模式与「对局域网提供服务」。
3. 引擎监听 `127.0.0.1:5353`，nftables 把 53 端口重定向过去；App 自身 UID 被豁免，避免上游查询回环。
4. 把路由器 DHCP 下发的 DNS 改成手机的内网 IP，并在路由器上劫持 LAN 的 53 端口，防止设备手动填公共 DNS 绕过。

### 与代理软件共存
Android 同时只允许一个 VPN。装了 FlClash / NekoBox 等代理应用时，请改用 ROOT 模式，或把代理的 DNS 指向 `127.0.0.1:5353`。
应用内「设置」页会给出可直接粘贴的配置片段，见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)。

## 架构

```
Compose UI ──JNI──> Go 引擎 (libgojni.so)
                     ├─ filter   规则解析 + 后缀树
                     ├─ routing  国内/国外判定
                     ├─ stats    计数 + 环形缓冲 + 客户端聚合
                     └─ core     dnsproxy.Proxy + RequestHandler
平台接入：VpnService(TUN)  或  libsu + nftables(53→5353)
```

详见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## Agent API（让 AI 维护它自己）

App 内置一个**只绑 127.0.0.1** 的 HTTP 接口，Token 在「设置」页生成，可随时更换。
任意 AI Agent 可用它读状态、抓日志、注入规则、备份恢复——形成"日志→分析→注入→持久化"闭环。

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `/health` `/status` `/logs` `/diagnose` | 连通性、运行状态、查询日志、诊断 |
| GET/POST | `/rules` | 读取/整体替换规则 |
| POST | `/rules/append` | **追加**规则（不覆盖），Agent 补漏专用 |
| GET/POST | `/settings` | 模式 / 端口 / 自启 / 局域网服务 |
| GET/POST | `/config` | 17 项引擎配置（上游/缓存/超时等），写后自动重启引擎 |
| GET/POST | `/lists` | 国内 / 国外分流列表 |
| GET/POST | `/backup` `/restore` | 全量导出 / 恢复，升级前后各一次保平安 |

电脑侧调试：`adb forward tcp:18553 tcp:18553`。完整指南见 [docs/AGENT-SKILL.md](docs/AGENT-SKILL.md)。

## 能力边界（请先读，避免误解）

本项目是 **DNS 层**过滤器。能拦：广告/追踪/恶意**域名**、广告 SDK 上报、局域网共享。
**拦不到**：与正片共用域名的视频贴片、开屏广告素材、已缓存广告、页面内元素、App 自带 DoH/DoT。
（1.0.2 增加了实验性无障碍开屏跳过，MIUI 真机未验证通过，不作为承诺能力。）
这是 DNS 技术的物理上限，不是实现缺陷；真机与 GitHub 专业 Hook 项目双重验证过同一结论，
详见 [docs/DESIGN.md](docs/DESIGN.md) 的"视频贴片广告技术方案研究"。

## 下载与构建（为什么本仓库不直接发 APK）

本仓库**不附带预编译 APK**，原因：`app/libs/engine.aar` 是 `gomobile` 产出的二进制，
入库会带来体积、可重复构建与供应链信任问题（见 `.gitignore`）。克隆后按下面「构建」一节自行生成即可，
产出与 Releases 一致。如需官方成品，请从 Releases 页下载由 CI 构建、签名的版本（若已发布）。

## 已知限制

- 引擎 AAR 同时编 `arm64-v8a` 与 `armeabi-v7a`（v1.0.7 起），覆盖 32 位 Android TV / 激光电视。
- 查询日志在内存环形缓冲中，重启不保留。
- 尚未提供 DoH/DoT **服务端**（上游加密已支持）。
- VPN 模式只截获明文 DNS，应用自带 DoH 会绕过。
- ROOT 模式依赖设备自带 `nft`；纯 iptables 设备暂不支持。
- DNS 层拦不掉与正片同域名的插播广告、已缓存广告。

## 许可证

**GNU General Public License v3.0 or later（GPL-3.0-or-later）**，全文见 [LICENSE](LICENSE)。

这是一份 **copyleft** 许可：你可以自由使用、修改、分发，但**任何基于本项目的衍生作品
（包括二次开发、改动后分发）都必须同样以 GPL-3.0 开源**，并保留原作者署名与许可声明。
不允许闭源套壳。若你的项目无法满足 GPL-3.0（例如必须闭源），请不要使用本代码。

第三方组件（dnsproxy / miekg-dns / quic-go / libsu / AndroidX 等）均为宽松许可
（Apache-2.0 / MIT / BSD），与 GPLv3 兼容；其原始声明与归属见 [NOTICE](NOTICE)。

本项目与 AdGuard Software Limited 无任何关联，未获其背书或赞助。
