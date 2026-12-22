# DNSGuard

一个开源的 Android **局域网 DNS 过滤服务器**：一台闲置安卓手机或电视盒子，就能让全屋设备共用同一套广告 / 追踪过滤与国内外分流。

- 引擎基于 [`AdguardTeam/dnsproxy`](https://github.com/AdguardTeam/dnsproxy)（Apache-2.0），通过 `gomobile bind` 编成 AAR 嵌入 APK，**不依赖外部二进制、不依赖 Magisk 模块、不需要 root**。
- 过滤、分流、统计、备份为本项目自研；UI 为 Kotlin + Jetpack Compose（Material 3）。
- **一台设备服务一个局域网**：电视不卡就装在电视上，卡就装在同一张网的手机上，全屋设备零安装。

> **状态：v1.2.7。** 引擎、Agent API、备份恢复、全屋共享均已在真机（MiTV-AZFP0 / Android 9）验证。
> 详细数据见 [docs/VERIFICATION.md](docs/VERIFICATION.md)，能力边界见下文，**请先读边界再评估**。

## 它能做什么，不能做什么

| 能做 | 做不到 |
|---|---|
| 拦截广告 SDK、追踪埋点、恶意域名（约 **9.5 万条**规则） | **视频贴片广告**（腾讯 / 爱奇艺 / 优酷的前贴） |
| 电视开机广告位、桌面推荐位、应用内广告位背后的请求 | 已缓存在本地的广告素材 |
| 减少后台预缓存流量、降低隐私上报 | 应用自带 DoH / DoT 时的解析 |
| 一台设备服务全屋，其他设备零安装 | 页面内元素、App 内置弹窗内容 |
| 每日自动备份配置，换机一键迁移 | — |

**为什么贴片拦不到**：广告与正片共用同一个域名和连接（服务端注入），DNS 只能看到域名、看不到 URL；
拦掉那个域名正片也会断。这是 DNS 技术的物理上限，不是实现缺陷。真机抓包、GitHub 专业 Hook 项目、
OpenWrt 上的 AdGuard Home 三路验证过同一结论，详见 [docs/DESIGN.md](docs/DESIGN.md)。

## 为什么不是又一个 AdGuard Home 套壳

| | 常见做法 | DNSGuard |
|---|---|---|
| 引擎形态 | 下载 AdGuard Home 二进制再 exec | Go 库编进 APK，无 W^X / 执行限制问题 |
| 许可证 | AdGuard Home 是 GPL-3.0 | 同样是 **GPL-3.0-or-later**：衍生必须开源，防止闭源套壳 |
| 国内外分流 | 再叠一个 ChinaDNS-NG 进程 | dnsproxy 的 `CustomUpstreamConfig` 按请求切上游组，各组独立缓存 |
| 全屋共享 | 需要 root 或旁路由 | **免 root**：双监听 `127.0.0.1:5353` + `0.0.0.0:5354` |
| 运维方式 | 手工改配置 | 内置 **Agent API**：AI 可读日志、诊断、补规则、备份恢复 |

## 功能

- **规则过滤**：hosts 格式、`||domain^`、`@@` 白名单、`$important`；后缀树匹配，命中域名及全部子域，不误伤形似域名。
- **规则订阅**：默认源 anti-ad + AdGuard DNS filter，合并后约 **94,900 条**，上限 10 万；每日自动刷新一次。
- **拦截响应**：默认 **NXDOMAIN**（让 App 立刻放弃重试），可选 `zero`。
- **国内外双上游分流**：国外列表优先、国内其次、未命中走默认组；支持 DoH / DoT / DoQ / DNSCrypt。
- **全屋共享**：开启后同时监听本机与局域网，路由器指一条 DNS 即全屋生效。
- **备份恢复**：`/backup` 导出全部配置（含订阅源），`/restore` 一键还原；每日自动备份，保留最近 3 份。
- **家庭收益汇总**：把"拦了多少次"翻译成可读结论，并明确标注未覆盖范围。
- **能力层级判定**：自动检测设备是否 root，给出对应的正确建议，不制造虚假预期。
- **无障碍弹窗清理**（实验性）：点掉带"跳过 / 关闭 / 以后再说"的安全控件；含付费词一律不点。
- 实时查询日志、拦截计数、缓存命中、客户端排行；前台服务 + 开机自启 + 15 秒看门狗；**引擎异常时自动断开隧道**，不会让全屋断网。

## 环境要求

| 组件 | 版本 |
|---|---|
| JDK | 21（AGP 9 最低 17） |
| Gradle | 9.9.4 |
| Android Gradle Plugin | 9.5.3 |
| Kotlin | 2.5.0（AGP 9 内置 Kotlin，未应用 `kotlin-android` 插件） |
| Compose BOM | 2026.12.00 |
| compileSdk / targetSdk | 37（minor 2）/ 37 |
| minSdk | 26 |
| Go | 1.27.5 |
| Android NDK | 28.2.13676358 |
| dnsproxy | **v0.87.1** |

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

产物：`app/build/outputs/apk/debug/app-debug.apk`（AAR 同时编 `arm64-v8a` 与 `armeabi-v7a`，覆盖 32 位电视盒子）。

> **fork 后必做：** Go module 路径为 `github.com/symi-daguo/dnsguard-android/engine-go`。
> 运行 `./scripts/rename-module.sh <你的GitHub用户名>` 一键改成自己的仓库路径，并按需修改 `applicationId` / `namespace`。

详见 [docs/BUILD.md](docs/BUILD.md)。CI 在 `master` 上运行（Go vet/test/交叉编译 + Android 单测 + 组装 debug APK）。

## 使用

### 单机模式（免 root，默认）
授予 VPN 权限即可。TUN 只路由虚拟 DNS 地址，普通流量不进隧道。
**必须关闭系统「私人 DNS」**，否则 DoT 会绕过过滤。

### 全屋共享（免 root，一个局域网只部署一套）
```bash
curl -s -X POST -H "X-DNSGuard-Token: $TOKEN" -H "Content-Type: application/json" \
     -d '{"enabled":true}' http://127.0.0.1:18553/lan
# 返回 address 形如 192.168.1.50:5354（5353 被系统 mDNS 占用，故用 port+1）
```
路由器侧任选一种：dnsmasq 加 `server=<设备IP>#5354`，或 DHCP 直接下发该地址为 DNS。
**只部署一套**——多套会互相抢 DNS。电视不卡就装电视上，卡就装同一局域网的手机上。

### ROOT 模式（可选，替换系统 DNS）
1. 设备已 root（Magisk / KernelSU / APatch 均可，**不需要刷任何模块**）。
2. 设置里打开 ROOT 模式与「对局域网提供服务」。
3. 引擎监听 `127.0.0.1:5353`，nftables 把 53 端口重定向过去；App 自身 UID 被豁免，避免上游查询回环。
4. 路由器 DHCP 下发手机内网 IP，并在路由器劫持 LAN 的 53 端口，防止设备手填公共 DNS 绕过。

### 与代理软件共存
Android 同时只允许一个 VPN。装了 FlClash / NekoBox 等代理应用时，请改用 ROOT 模式，
或把代理的 DNS 指向 `127.0.0.1:5353`。应用内「设置」页给出可直接粘贴的配置片段，
见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)。

### 想进一步去掉视频贴片
DNS 层无法做到。能真去贴片的只有应用层 Hook，**需要 root**（LSPosed + 视频模块），
或改用可 root 的闲置手机接 HDMI 顶替电视盒子。机型选择、避坑清单与风险说明见
[docs/AGENT-SKILL.md](docs/AGENT-SKILL.md) 的「三层能力与 root 路径」。

## 架构

```
Compose UI ──JNI──> Go 引擎 (libgojni.so)
                     ├─ filter   规则解析 + 后缀树
                     ├─ routing  国内/国外判定
                     ├─ stats    计数 + 环形缓冲 + 客户端聚合（上限 256）
                     └─ core     dnsproxy.Proxy + RequestHandler
平台接入：VpnService(TUN)  或  libsu + nftables(53→5353)
持久化：DataStore(配置/规则) + SharedPreferences(订阅/备份时间) + 每日自动备份(最多 3 份)
```

详见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## Agent API（让 AI 维护它自己）

App 内置一个**默认只绑 127.0.0.1** 的 HTTP 接口（`/api/lan` 可开局域网，仍强制 Token），Token 在「设置」页生成，可随时更换。
**1.0.12 起默认随 App 启动自动开启**，无需手动找开关。

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `/health` `/status` `/logs` | 连通性、运行状态、查询日志 |
| GET | `/diagnose` | 三步定位：引擎 / 隧道 / 私有 DNS |
| GET | **`/report`** | 结构化报告：引擎状态、拦截分类、家庭收益、能力层级、边界说明 |
| GET | **`/ad-candidates`** | 从日志筛出漏拦广告域名，带 `safeToBlock` 分类 |
| GET/POST | **`/api/lan`** | Agent API 的局域网访问开关（默认仅本机；开启后仍需 Token） |
| GET | **`/selftest`** | 端到端自检：查真实广告域名是否被拦、正常域名是否可解析 |
| GET | **`/clients`** | 客户端排行：查询量、拦截量、占比、活跃状态（**DNS 活跃度，非带宽**） |
| GET/POST | `/rules` · POST `/rules/append` | 读取 / 整体替换 / **追加**规则（不覆盖） |
| GET/POST | `/settings` `/config` `/lists` | 模式 / 端口 / 自启 / 局域网 / 17 项引擎配置 / 分流列表 |
| GET/POST | **`/lan`** | 全屋共享开关与局域网地址、路由侧配置指引 |
| GET/POST | **`/subscriptions`** · POST **`/subscriptions/fetch`** | 社区规则订阅源读写 / 立即拉取合并 |
| GET | **`/export/adguard`** | 导出 AdGuard Home / dnsmasq 可用的规则文本（供路由器做全屋放大） |
| GET/POST | `/backup` `/restore` | 全量导出 / 恢复（含订阅源、引擎配置、局域网设置） |
| GET | **`/backups`** · **`/backups/{name}`** | 列出 / 下载每日自动备份 |
| GET/POST | `/splash-skip` | 无障碍弹窗清理开关 |

电脑侧调试：`adb forward tcp:18553 tcp:18553`。完整客户版操作手册见 [docs/AGENT-SKILL.md](docs/AGENT-SKILL.md)。

## 资源占用（实测，MiTV-AZFP0 / Android 9 / 2GB）

| 指标 | 3 万条规则 | 9.5 万条规则（当前默认） |
|---|---|---|
| PSS | 55.3 MB | **98.9 MB** |
| DNS 延迟 | 7.4 ms | **11.7 ms** |
| Native Heap | 6.7 MB | 7.0 MB |
| 崩溃 / ANR / 自身错误日志 | 0 | 0 |

查询日志为内存环形缓冲，**不写磁盘**；规则每日最多写一次；自动备份最多 3 份（约 6.5 MB）。

## 已知限制

- 查询日志与拦截计数在内存中，**重启归零**（配置与规则不丢，见备份机制）。
- 尚未提供 DoH/DoT **服务端**（上游加密已支持）。
- VPN 模式只截获明文 DNS，应用自带 DoH 会绕过。
- ROOT 模式依赖设备自带 `nft`；纯 iptables 设备暂不支持。
- 电视端 Compose Switch 不吃遥控器点击，高级设置需通过 Agent API 或手机端完成。
- 无障碍弹窗清理为实验性：仅匹配短标签与安全 id，含付费词的控件一律不点。

## 许可证

**GNU General Public License v3.0 or later（GPL-3.0-or-later）**，全文见 [LICENSE](LICENSE)。

这是一份 **copyleft** 许可：可以自由使用、修改、分发，但**任何基于本项目的衍生作品
（包括二次开发、改动后分发）都必须同样以 GPL-3.0 开源**，并保留原作者署名与许可声明。
不允许闭源套壳。若你的项目无法满足 GPL-3.0（例如必须闭源），请不要使用本代码。

第三方组件（dnsproxy / miekg-dns / quic-go / libsu / AndroidX 等）均为宽松许可
（Apache-2.0 / MIT / BSD），与 GPLv3 兼容；其原始声明与归属见 [NOTICE](NOTICE)。

本项目与 AdGuard Software Limited 无任何关联，未获其背书或赞助。
