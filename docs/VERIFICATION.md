# 验证记录（v1.0.11，2026-12-08）· 腾讯视频（云视听极光 / com.ktcp.video）

| 检查项 | 实测 |
|---|---|
| 规则数 | 69 → 77 |
| `vv6.video.qq.com`（广告视频域） | NXDOMAIN 已拦 |
| `vv.video.qq.com`（正片 CDN） | 正常解析，未误伤 |
| `pgdt.gtimg.cn`（广点通） | NXDOMAIN 已拦（原规则只有 `pgdt.ugdtimg.com`） |
| `v2.reachmax.cn`（ReachMax） | NXDOMAIN 已拦 |
| 腾讯视频冷启动 | 33 查询 / 6 拦截 / 27 放行 |
| 开屏广告 | 素材已拦（黑屏），但 `AdLandingPageActivity` 广告位仍在，按 OK 仍会进落地页 |

**关于贴片的诚实说明**：`vv6.video.qq.com` 是社区公认的"广告专用视频域"（正片走 `vv`），
拦它理论上可让前贴片无素材可播；但腾讯视频 UI 为自绘、adb 无法自动点播，本轮**未完成
播放实测**，需人工播放确认。若播放异常，回滚 `||vv6.video.qq.com^` 即可。

# 验证记录（v1.0.10，2026-12-08）· 小米盒子 MiTV-AZFP0（Android 9 / armeabi-v7a）

| 检查项 | 实测 |
|---|---|
| 安装 | `primaryCpuAbi=armeabi-v7a`，32 位 `libgojni.so` 生效（ABI 修复验证） |
| 引擎/VPN | 引擎运行，`tun0`，`DnsAddresses: 10.111.0.2`，`VPN CONNECTED` |
| 正常域名 | baidu / qq.com / mi.com 全部正常解析 |
| 广告域名 | doubleclick.net、google-analytics.com、ads.doubleclick.net → NXDOMAIN |
| 银河奇异果启动 | 111 查询 / 20 拦截 / 91 放行，规则 69 条 |
| 转发错误 | 0（修复前持续 `Poll timed out`） |

**根因**：该 ROM 上，隧道内 UDP 发往 127.0.0.1:5353 不投递（loopback 走 VPN 网络），
引擎永远收不到包。改为 **DNS-over-TCP**（引擎本就监听 TCP/5353）后解决。
早前的 `addDisallowedApplication` / `protect()` 实验已移除——隧道只路由 DNS 虚拟地址，
引擎上游本就不经过隧道，无需豁免。

**TV 操作限制（重要）**：MiTV 盒子无触摸设备，`input tap` 对系统级对话框（VPN 授权）
无效，D-pad 也无法让按钮获得焦点。可用 `adb shell appops set io.github.dnsguard
ACTIVATE_VPN allow` 预授权绕过；或插 USB 鼠标点一次。

**边界**：视频贴片（爱奇艺 99s、优酷 65s）与正片同域，DNS 层无法去除。

# 验证记录（v1.0.9，2026-12-07）

## 光峰/小米「完全不去广告」根因与修复（以设备日志为准）

| 证据 | 结论 |
|---|---|
| `logcat: establish() returned null; VPN permission missing?` | force-stop 后 MIUI 撤销 VPN 授权，隧道建不起来 |
| `aliveFlag` 在 start() 即置 true | `/diagnose` 谎报 vpnTunnelAlive，掩盖了故障 |
| `boot()` 中引擎已跑时 `onFailure{return}` | 永远走不到 `DnsVpnService.start()` |
| `watchdog` 只重启引擎 | 隧道断开后无人重建 |
| `dumpsys connectivity`：`VPN CONNECTED` / `tun0` / `DnsAddresses: [/10.111.0.2]` / `Uids: {0-99999}` | 正常时 VPN 确实全量接管 DNS |
| 爱奇艺播放期间全部域名在 `*.ptqy.gitv.tv` | 规则未覆盖 → 全 allow；贴片与正片同域，加规则也拦不到 |

**修复后闭环实测**：force-stop → `VPN CONNECTED`=0 → 打开 App → 自动重建，
`VPN CONNECTED`=1、`DnsAddresses: [/10.111.0.2]`、engine=true、74 规则保留、0 崩溃。

**仍需用户处理**：厂商电池白名单（无限制），否则系统仍会杀进程；爱奇艺贴片无法去除。

# 验证记录（v1.0.7，2026-12-07）

## 光峰激光电视（Android 9）"引擎未运行"根因与修复

| 项目 | 结论 |
|---|---|
| 现象 | 投影上 VPN 授权成功，但界面显示"引擎未运行" |
| 根因 | 引擎 AAR 只含 `arm64-v8a` 的 `libgojni.so`；光峰激光电视（B300 MT9669 / D30 T972，Android 9）为 **32 位（armeabi-v7a）** 系统，native 库加载失败，`UnsatisfiedLinkError` 被 `runCatching` 吞掉，故不崩溃但起不来 |
| 旁证 | 光峰投影的 TVBox 推荐包是 `leanback-armeabi_v7a`，确认 32 位 ABI |
| 修复 | `build-engine.sh` 改为 `-target=android/arm,android/arm64`；APK 同时含 v7a 与 arm64 的 `libgojni.so` |
| 附带修复 | 删除脚本里的 `go mod tidy`/`go get -tool`（会重写模块图导致 gomobile "no exported names"） |
| 验证 | APK ABI 检查双架构齐全（23MB）；小米手机 1.0.7 覆盖安装保留 74 规则、引擎运行、0 崩溃 |

**投影侧待办**：需在投影上允许一次 adb 调试（当前 `unauthorized`），或用 U 盘安装 1.0.7 后观察
仪表盘"引擎运行中 / 总查询增长"确认生效。

# 验证记录（v1.0.6，2026-12-07）

## 客户快速上手流程端到端验证

| 步骤 | 实测 |
|---|---|
| adb devices / forward | 通过 |
| `/health` | version 1.0.6 |
| `/diagnose` | engineRunning=true, splashServiceActive=true, rules=69→74, blockedRecent=33 |
| `/ad-candidates` | 识别 6 个可拦广告域名（tracking.miui / sdk.adx / 66mobi / pangolin / umeng / api.ad.xiaomi），15 个播放域名全标禁拦 |
| 注入闭环 | 5 条 `POST /rules/append` → added=5, applied=74 |
| 备份 | `/backup` 导出 9 字段 JSON |
| 升级不丢库 | 覆盖安装 1.0.6 → 74 条规则全部保留，引擎自恢复，0 崩溃 |

**结论**：客户 Agent 可用一份 Skill 完成"连接→自检→补规则→备份"全流程；局域网共享走
同份 `/backup` JSON 在设备间同步规则，不漂移。视频贴片仍不可去（内容层边界）。

# 验证记录（v1.0.5，2026-12-07）

## Agent 广告发现闭环 + 状态复核

| 项目 | 实测 |
|---|---|
| 无障碍状态 | dumpsys + settings + API 三处一致：**已启用**（上轮"掉了"判断有误） |
| 引擎 | running=true，69 规则，177 拦截，errors=0，PSS 42MB |
| 当前画面 | 《潜伏》贴片 70 秒 + "会员可关闭此广告"，无跳过按钮 |
| `/ad-candidates` 分类 | 用真实日志域名验证：7 个广告 SDK（pangolin/miaozhen/1rtb/66mobi/adx/reachmax/h-adashx）判 SAFE；4 个播放 CDN（player-gw/cibntv/alicdn/atm.youku）判 NO |
| 崩溃/ANR | 0 |

**结论**：Agent 可自动补拦广告 SDK 域名，但视频贴片因同域仍不可去。
# 验证记录（v1.0.4，2026-12-07）

## "还是有广告"最终确认

| 检查项 | 实测结果 |
|---|---|
| 引擎 | running=true，69 规则，errors=0 |
| 无障碍服务 | 曾掉线：adb `settings put` 写入的服务被 MIUI 重置（列表里消失）→ 已恢复 |
| 当前画面 | 《秋蝉》详情页，视频贴片 101 秒倒计时 + "会员可关闭此广告" |
| 贴片视频段 | `player-gw-tsl.youku.com` / `vali-g1.cp31.ott.cibntv.net` 与正片同域 |
| vali-g1 拦截实验 | 加规则后无改善，已回滚到 69 条干净规则 |
| 1.0.4 状态检测 | `/diagnose` 报 `splashServiceActive`，`/splash-skip` 报 `serviceActive`；0 崩溃 |

**结论**：用户看到的广告分两类：
1. 开屏广告 — 无障碍跳过有效，但服务被 MIUI 重置后会失效；需在系统设置里**手动重新授权**（脚本写入不持久）。
2. 视频贴片 — DNS 与无障碍都无法去除，当前画面即为实证。1.0.4 的 `/diagnose` 会明确告知边界。

# 验证记录（v1.0.3，2026-12-07）

## "大部分能播，有的不行"根因与修复

| 现象 | 取证 | 结论 |
|---|---|---|
| 开屏广告大部分能跳 | 无障碍服务常驻，冷启动多数自动点掉"跳过广告" | 1.0.2 生效 |
| 点进视频仍有贴片 | 当前《潜伏》详情页实测：65 秒倒计时 + "会员可关闭此广告"；视频段走 `player-gw-tsl.youku.com`（allow） | DNS 层物理边界，拦则正片一起没；贴片无"跳过"按钮，无障碍也点不到 |
| **引擎没运行** | `/status` 显示 `running:false`，原因是上轮清理测试数据时把 `autostart` 设成了 false | 1.0.3 修复：进程启动自动恢复引擎 |

**1.0.3 验证**：`am kill` → 打开 App → 引擎自动运行（69 规则 / errors 0 / 0 崩溃）。
DNS 拦截恢复后优酷启动实测 22 次拦截（beizi/pangolin/yk-ssp/cad 等广告 SDK 域名）。

**结论**：DNSGuard 能稳定做到"广告 SDK/统计域名拦截 + 开屏自动跳过"；
优酷视频贴片属内容层，当前技术栈（DNS + 无障碍）都无法去除。

# 验证记录（v1.0.2，2026-12-07）

## 开屏跳过（AccessibilityService）实现与验证状态

| 项目 | 结果 |
|---|---|
| 调研 | GKD（45.9k★，GPL-3.0）全局开屏规则证明无障碍点击可行 |
| 节点取证 | 优酷开屏按钮 `text="跳过广告"` / `id=splash_ad_txt_skip` 在无障碍树可见 |
| 实现 | SplashSkipService + Scopes + 设置页开关 + GET/POST /splash-skip；编译通过、0 崩溃 |
| **真机验证** | **未通过**：MIUI 上服务连上、事件收到，但 3 次冷启动仅 1 次无开屏按钮，其余仍有；无成功点击日志 |
| 根因诊断 | `rootInActiveWindow` 在快速切换时指向 DNSGuard 自身 UI；改 `event.source` 后仍未稳定命中 |
| 处理 | 迭代 5 轮未达可用，按纪律停止；功能标记**实验性**，不作为已验证能力承诺 |

**不回归项**：1.0.2 引擎、DNS 拦截、Agent API、内存（PSS 38MB）、0 崩溃/ANR 均正常。

# 验证记录（v1.0.1，2026-12-07）

## 早晨优酷广告复查：两个真 bug 根治（v1.0.1，小米真机 Android 17）

| 发现 | 根因 | 修复 |
|---|---|---|
| errors 累积 1426/5090 查询 | `defaultUpstreams=[]`，未匹配列表的 PTR 反查报 `no upstream specified` | 默认上游填 `223.5.5.5:53` + `119.29.29.29:53`，修复后 errors=0 |
| 播放域名被当广告拦 | `||valipl.cp31.ott.cibntv.net^` 等 5 条误伤——社区 2026-07 实测确认是视频流 CDN | 移除 5 条，补 10 条确认广告域名（mmstat/gdtimg/pangolin/adx-open-service 等） |

**真机验收（1.0.1）**：69 条规则、errors=0、启动优酷拦截 19 次（sdk.beizi.biz / adx-data-u1.ubixioe.com /
api.yunxish.com / mobads.baidu.com / youku-sdk.voiceads.cn 等）、PSS 44.8MB、0 崩溃。

**诚实边界（3 次冷启动实测）**：优酷开屏广告（淘宝双12）3/3 次出现；视频贴片同样存在。
根因：素材走 `hudong.alicdn.com` / `ykimg.alicdn.com` / `player-gw-tsl.youku.com` 等同域 CDN，
DNS 层无法区分广告与正常内容。拦截这些域名会导致播放失败——这是物理边界，不是配置问题。

# 验证记录（v1.0.0，2026-12-06）

## 1.0.0 公开发行版完整验收（小米真机 / Android 17）

| 检测项 | 结果 |
|---|---|
| 版本一致性 | APK versionName 1.0.0 / versionCode 100；`/health` 返回 1.0.0 |
| Go 引擎单测 | core / filter / routing / stats / suffix 全绿 |
| Android 单测 | testDebugUnitTest 通过 |
| 引擎运行 | VPN 模式 tun0 建立，监听 127.0.0.1:5353，64 条规则加载，持续运行无中断 |
| 实际拦截 | 启动优酷触发 10 次拦截 / 8 个广告域名：valipl.cp31.ott.cibntv.net、adx-core.youku.com、yk-ssp.ad.youku.com、umeng 系、nbsdk-baichuan.alicdn.com |
| Agent API | 9 个 GET 端点全部 200（health/status/logs/rules/diagnose/settings/config/lists/backup）；无 Token 返回 401 |
| 内存 | 空闲 PSS 71.8MB / RSS 195MB（跑优酷时 87.8MB / 208MB），无泄漏增长 |
| 日志缓冲 | main/system ring 均 2MiB，正常滚动 |
| 崩溃 / ANR | 0 次 FATAL EXCEPTION / 0 次 ANR |
| 数据持久化 | 覆盖安装（不卸载）后 64 条规则与全部设置保留 |

# 验证记录（v0.0.14，2026-12-06）

## Agent 全功能 API / R8 序列化修复 / 备份闭环（v0.0.14，2026-12-06）

| 项目 | 结果 |
|---|---|
| API 覆盖 | 7 → 16 端点：新增 settings/config/lists/rules-append/backup/restore 读写，Agent 可完整维护 App |
| R8 bug 根治 | `/config` 曾返回 `{}`：R8 剥离 kotlinx.serialization 生成的 serializer；改手动 buildJsonObject/parseConfig，17 字段完整返回 |
| 日志→注入闭环 | `POST /rules/append` 实测 added=1、applied=65，注入规则写入 DataStore 并生效 |
| 覆盖安装 | 写入 autostart=true + 注入规则 + 分流列表 → 覆盖安装（不卸载）→ 三项全部保留 |
| 备份恢复 | `GET /backup` 导出 9 字段（含 config 17 字段）；`POST /restore` 返回 200，数据完整恢复 |
| 崩溃 | 0 FATAL/ANR；MIUI 偶发回收后台进程属系统策略，重启即恢复 |

---

# 验证记录（v0.0.12，2026-12-06）

## Go 工具链 / OpenWrt 映射 / Agent 闭环 / 持久化（v0.0.12，2026-12-06）

| 项目 | 结果 |
|---|---|
| Go 工具链 | 联网核对官方最新稳定版 = go1.27.4；下载 65MB，SHA256 `91a44a2b…0bb4` 与官方一致；安装到 `~/sdk/go1.27.4` |
| Go 单测 | `GOPROXY=https://goproxy.cn,direct` 下 `go test ./...` 全绿：core / filter / routing / stats / suffix 全通过（首次 proxy.golang.org 超时，切镜像后通过） |
| OpenWrt 映射 | 拓扑 5 个核心能力（ChinaDNS-NG 分流 / Dnsmasq 53 / 双 AdGuard Home 过滤缓存 / 双上游 / 客户端统计）APK 已全部对应，详见 DESIGN.md 映射表；纯文档化，零代码改动 |
| Agent 闭环 | Skill 增加可执行脚本：读 `/logs` → 找 allow 的广告域名 → 追加 `||domain^` → POST 持久化 → 验证；复用现有 POST /rules，零新增端点 |
| 持久化 | 真机标记验证：写入 `||persistence-check.invalid^` → 覆盖安装（不卸载）→ 标记仍在 → 启动引擎后规则数 34；证明 DataStore 覆盖安装不丢 |
| 版本一致性 | 0.0.12 起 /health 已用 PackageManager 动态读版本，不再硬编码 |
| 无会员真机验证 | **退出会员账号后播放免费内容，贴片广告仍然存在**（截图显示 110-114 秒倒计时 +「会员可关闭此广告」）。此前会员态"无广告"是账号权益，不是 DNS 效果 |
| 广告 SDK 拦截 | 无会员播放抓包发现 14 个 allow 的广告域名，Agent 闭环补规则后 `cad.youku.com` / `sdk.beizi.biz` / `mobads.baidu.com` / `api-access.pangolin-sdk-toutiao.com` 等全部 block（186 拦截 / 393 查询）；规则已固化进 APK DEFAULT_RULES（33→47 条） |
| 贴片广告边界 | 贴片视频流与正片共用播放 CDN（`player-gw-tsl.youku.com` / `vali-g1.cp31.ott.cibntv.net`），DNS 无法区分，拦则视频黑屏。**不承诺去除视频贴片广告**，需浏览器/客户端内容拦截器配合 |
| 贴片方案穷尽研究 | 联网+GitHub 对比 4 条路径并真机验证：A 拦 CDN 子域（社区老规则 16 条实加后贴片仍播 108 秒、相关域名零请求→失效）；B HTTPS MITM 改 JSON（有效但需 gVisor netstack+CA 证书，架构级）；C LSPosed Hook（需 root）；D 无障碍点跳过（无跳过控件→无效）。详见 DESIGN.md 决策表 |
| Shizuku 专项核查 | 已装 Shizuku(moe.shizuku.privileged.api)，但其实测 shell uid(2000) 对 `/system/etc/security/cacerts` 写入返回 `Read-only file system`；静态解析优酷 11.2.25 的 `network_security_config.xml`：`src="user"` 仅在 `debug-overrides`，base-config 无用户 CA、targetSdk=36 → Shizuku ADB 模式装不了系统 CA，MITM 对优酷无效 |
| GitHub 开源项目调研 | 开源免费前提放开 root 后拉源码核对：`2909272751/video-lsposed`（Apache-2.0、14k 行、优酷规则独立）真机实测记录显示**腾讯视频前贴已解决**（有对照臂因果证据），但**优酷 11.2.x 前贴六次尝试全部失败**（素材由快手联盟进播放页前预取，0 命中），爱奇艺也未解决。证明贴片解法在目标 App 进程内 Hook，不在 DNS 层 |
| 社区规则部分价值 | 虽贴片未去，但 `apiv4-iyes.youku.com` / `acs4baichuan.m.taobao.com` 等广告 SDK 域名被新拦（64 条规则），广告上游请求被削 |

---

# 验证记录（v0.0.11，2026-12-06）

## 对标与融入 / 改名去广告 / API 稳定性根治（v0.0.11，2026-12-06，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| 对标分析 | 联网核对 AdGuard Home / Pi-hole + 4 张 AdBlocker Pro 截图；DNS 可落地项已融入，内容层功能明确排除（见 DESIGN.md） |
| 改名 | APK label `去广告`（aapt badging 确认）；图标三字「去广告」金色立体铺满居中；内部「全真派专属」不动 |
| 白名单 | 规则页新增输入框，`@@||domain^` 追加并应用；API 实测 33→34 条规则，引擎接受 |
| 安全上网 | Skill 给出两个实测可达的订阅 URL（AdGuard 4.9MB / StevenBlack 2.4MB，均 HTTP 200） |
| API 版本 | `/health` 返回 0.0.11，改用 PackageManager.versionName，根治硬编码漂移 |
| 稳定性 bug 根治 | 大 body POST 曾卡 15s 并崩溃服务：根因 Content-Length 按字节、BufferedReader.read 按字符；重写为单字节流解析 + 连接级异常隔离 |
| 压力验证 | 746 字节 POST 25ms 返回 200；连续 20 次请求 0 失败；服务端口持续监听、0 崩溃 |
| 去广告 | 优酷播放《变形金刚：超能勇士崛起》无贴片广告；60 查询 / 19 拦截，拦截项全为广告 SDK 域名 |
| 资源 | PSS 80MB；日志 main/system 均 512KiB/2MiB；0 次 FATAL/ANR |
| 已知限制 | Go 引擎单测未跑：go.mod 要求 Go 1.27.4，本机 1.26.2 且 toolchain 下载超时；本次未改引擎代码，AAR 为预编译产物 |

---

## 全真派专属品牌 / 卡片居中 / Skill 局域网指南（v0.0.10，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| 品牌 | 顶部改「全真派专属」+ `DAGUO · DNSGUARD`；去掉 App 内重复 Logo 图片（APK 图标保留） |
| 卡片居中 | Tab 卡 72dp、指标卡 92dp、操作卡 48dp + 垂直居中；真机截图确认图标文字不再靠上 |
| Skill 局域网 | AGENT-SKILL.md 新增完整局域网共享部署：ROOT 前置、开关、DNS 指向、关 DoT、验证、排错、安全边界 |
| API 版本 | `/health` 返回 version 0.0.10（修正了硬编码 VERSION 常量） |
| 去广告 | B站/优酷播放正常、无贴片广告；统计 86 查询 / 1 拦截（B站场景） |
| 资源 | PSS 76MB；日志 main/system 均 512KiB/2MiB；0 次 FATAL/ANR/OOM |
| 崩溃 | 全流程 0 FATAL（修复了 0.0.9 曾用 adaptive-icon XML 作 painterResource 的崩溃） |

---

## Logo 铺满 / 输入框居中 / 局域网修复（v0.0.9，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| Logo | 铺满方形、无圆圈无边框；DAGUO 与「大锅」视觉同大、整体居中、体积适中；真机截图确认 |
| 输入框 | HTTPS（国外上游）单行 56dp 固定高度、文字垂直居中，不再靠上；拦截响应同样居中 |
| 启动崩溃修复 | `painterResource` 不支持 adaptive-icon XML，改用 `drawable/logo_brand.png`；修复后 0 FATAL |
| 局域网共享 | 修复引擎监听：`ROOT + 对局域网提供服务` 时绑 `0.0.0.0:5353`（原写死 127.0.0.1 导致共享不可用）；AI API 仍只绑 127.0.0.1 |
| 优酷真机 | 播放《变形金刚：超能勇士崛起》正常、无贴片广告；API `/status` 显示 140 查询 / 56 拦截 / 84 放行，33 条规则 |
| API | 监听 127.0.0.1:18553，`/status` 与 UI 统计一致；Token 鉴权正常 |
| 资源 | PSS 74MB；日志 main 1MiB/2MiB、system 596KiB/2MiB；0 次 FATAL/ANR/OOM |
| 局域网验证边界 | 测试机无 ROOT 且无 `nft`，无法真机跑通重定向；代码级修复 + 拓扑与方案见 COEXISTENCE.md 场景四 |

---

## AI Agent API / Logo 微调（v0.0.8，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| Logo | 去掉勾与横杠；DAGUO 拼音缩小、中文「大锅」放大、两者居中；真机截图确认 |
| 背景 | 光斑由圆形改为椭圆形，与椭圆 Logo 呼应；完整渐变无断层 |
| API 启动 | 服务监听 `127.0.0.1:18553`（非 0.0.0.0）；App 重启按配置自动恢复 |
| `/health` | `{"ok":true,"service":"dnsguard-agent-api","version":"0.0.8"}` |
| `/status` | 启动后 `running:true, rules:33, listen:[127.0.0.1:5353], total:7, blocked:2` |
| `/logs` | 返回最近 200 条结构化 JSON（domain/action/route/cached/ms/error），实测 7 条 |
| `/rules` GET/POST | 读回 642 字符规则；POST 测试规则 `applied:1`，恢复后 33 条 |
| `/diagnose` | 引擎未运行时给出「先启动」建议，运行时给出拦截统计与补规则建议 |
| 鉴权 | 无 Token → 401；更换 Token 后旧值立即 401、新值 200（服务不中断） |
| 竞态修复 | 更换 Token 不再 stop/start 服务，改为每次请求实时读取 Token，规避 EADDRINUSE |
| 资源 | PSS 71MB；日志缓冲 512KiB/2MiB；0 次 FATAL/ANR/OOM/EADDRINUSE |
| Skill | `docs/AGENT-SKILL.md` 可复制给任意 Agent，含接口表、标准排障流程、安全约束 |

---

## 品牌修正 / 背景重做 / 规则补强（v0.0.7，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| 品牌 | 全部改为「大锅」+ `DAGUO · DNSGUARD`，**无「拼」字**（源码/UI/文档全局零残留） |
| Logo | 拼音 `DAGUO` 金色立体字为主体、中文「大锅」小字、椭圆、留白充足不贴边 |
| 背景 | 重做为铺满全屏的垂直渐变 + 三层 anchored 径向光斑，真机截图确认**无断层/无色块/无白边** |
| 水印 | 截图文件本身无「AI 生成」字样（对话预览层标记，非文件内容） |
| 规则 | 从 21 条扩到 33 条，新增真机抓包得到的广告端点：`tanx.com`、`adn-plus.com.cn`、`voiceads.cn`、`innoads.cn`、`funsdata.com.cn`、`snssdk.com`、`volces.com` 等 |
| 优酷真机 | 播放《变形金刚：超能勇士崛起》正常，无贴片广告；查询日志显示 `df.tanx.com`、`ef-dongfeng.tanx.com` 红色拦截 0ms；视频 CDN `*.cp31.ott.cibntv.net` 正常放行 |
| 误杀检查 | 视频 CDN（`valipl10.cp31.ott.cibntv.net`、`player-gw-tsl...`、`pss.alicdn.com`）均为绿色放行，播放流畅，无误杀 |
| 拦截量 | 补规则后同一场景拦截从 4 条升至 39 条（134 查询 / 39 拦截 / 95 放行） |
| 开机自启 | 只验证「具备条件」：BootReceiver 已注册、`RECEIVE_BOOT_COMPLETED` 已授予；**未重启手机**（避免锁屏后无法进入） |
| 稳定性 | 后台常驻采样 2.5 分钟（5 次/30s）：PSS 96.6→101.4 MB（+5MB 后趋稳，无泄漏）；日志恒定 1MiB/2MiB 环形缓冲；0 次 FATAL/ANR/OOM；详见下方采样记录 |

### 常驻采样原始记录（23:16–23:18）
```
T0  PSS 96.6MB   MemAvailable 4.80GB   log 1MiB/2MiB
T1  PSS 101.1MB  MemAvailable 4.74GB   log 1MiB/2MiB   errors=0
T2  PSS 100.8MB  MemAvailable 4.67GB   log 1MiB/2MiB   errors=0
T3  PSS 100.8MB  MemAvailable 4.65GB   log 1MiB/2MiB   errors=0
T4  PSS 101.3MB  MemAvailable 4.59GB   log 1MiB/2MiB   errors=0
T5  PSS 101.4MB  MemAvailable 4.58GB   log 1MiB/2MiB   errors=0
```
写盘：查询日志为内存环形缓冲（不落盘），配置仅在用户改动时写 DataStore，
引擎缓存全在内存 —— 常驻期间无持续写盘，不会反复擦写存储。

### 能力边界（保持如实）
开屏图片广告、信息流图片广告（优酷首页淘宝双12 banner 会跳微信小程序）走正常内容 CDN 或
直接跳转，DNS 层无法去除；这类属于 App 内嵌运营位，不是 DNS 可拦截的广告域名。

---

## UI 重构与多平台验证（v0.0.6，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| UI 设计系统 | Liquid Glass 黑金、大锅拼品牌居中、椭圆立体字 Logo、Material Icons 矢量图标、无 emoji |
| 响应式 | `BoxWithConstraints` 三档（手机单列 / 平板 Rail / TV 宽布局）；LEANBACK_LAUNCHER + banner 声明；遥控器焦点环与初始焦点 |
| 一页完整 | 1280×2772 竖屏下品牌+4 Tab+启动停止+4 指标卡+路由+客户端+共存摘要全部在一屏 |
| Tab 点击 | 修复点击不生效（原 `.clickable { }` 空实现），真机验证切换查询日志正常 |
| 构建 | `testDebugUnitTest` + `assembleDebug` + `assembleRelease` 全通过；R8 minify + lintVital 通过 |
| release 正式版 | `io.github.dnsguard` v0.0.6（versionCode 6），12MB，与 debug 版 `io.github.dnsguard.debug` 不同包名可共存 |
| B站 | 38 查询 / 5 拦截 / 33 放行；`sdkreport.e.qq.com`、`xs.gdt.qq.com` 被拦；无贴片广告 |
| 优酷 | 103 查询 / 4 拦截；视频《变形金刚7》正常播放，提示「88VIP 已跳过前贴片」（账号权益）；首页信息流图片广告仍存在（见边界） |
| 爱奇艺 | 216 查询 / 4 拦截；视频正常播放，无贴片广告；播放器小窗布局为 App 自身行为 |
| 资源占用 | DNSGuard 158MB PSS / 40 线程；日志环形缓冲 2MiB 内；无 FATAL/ANR/OOM |

### 能力边界（如实说明）
- DNS 层只拦「有独立广告域名且走明文 DNS」的请求；开屏图片广告、信息流图片广告
  （优酷淘宝双12、爱奇艺 banner）走正常内容 CDN，DNS 过滤无法去除。
- App 内置 DoH / 写死 IP 的广告端点同样绕过。
- VIP 账号的「跳过前贴片」是平台权益，非 DNSGuard 效果。

---

## 真机去广告验证（v0.0.4，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| 规则 | 内置规则从 6 条扩到 21 条，覆盖国内广告/追踪 SDK 域名 |
| 播放场景 | B站 App 播放《名侦探柯南》剧场版流媒体 |
| DNS 统计 | 总查询 38 · 拦截 5 · 放行 33 · 命中缓存 7 |
| 实际拦截域名 | `sdkreport.e.qq.com`、`xs.gdt.qq.com`（腾讯广点通广告端点） |
| 正常放行域名 | `upos-sz-*.bilivideo.com`（视频 CDN）、`api.bilibili.com` |
| 播放效果 | 视频正常播放到正片，无贴片广告，无加载失败 |
| 内存 | DNSGuard 158 MB PSS / 290 MB RSS / 40 线程；系统 MemAvailable 3.4 GB |
| 日志 | logcat main/system 各 2 MiB 环形缓冲，占用在环内；DNSGuard 无 FATAL/ANR/OOM |
| 开机自启 | BootReceiver 已注册、权限已授予；autostart 默认关闭（用户可在设置页开启） |

---

## 真机验证（v0.0.3，2026-12-05，小米真机 / Android 17）

| 项目 | 结果 |
|---|---|
| 安装 | `io.github.dnsguard.debug` versionCode 3 / versionName 0.0.3，debug 签名，arm64-v8a |
| 启动 | 进程正常，`libgojni.so` 加载成功，界面显示「引擎 0.0.1 · 运行中 127.0.0.1:5353」 |
| VPN 建立 | `tun0` 建立，DNS server 10.111.0.2，路由 10.111.0.2/32 → tun0，bypassable=false |
| 域名放行 | `www.baidu.com` / `www.qq.com` 解析返回真实公网 A 记录（具体 IP 随 CDN 变化，从略） |
| 域名拦截 | `doubleclick.net` 返回 NXDOMAIN（ping unknown host） |
| 统计/日志 | 仪表盘「总查询 12 · 拦截 1 · 放行 11」；查询日志逐条显示 allow/block 与耗时 |
| tun0 收发 | rx 1666 bytes / tx 1151 bytes，双向正常 |
| 稳定性 | 无 FATAL / ANR，进程持续存活 |

### 真机发现并修复的问题

1. v0.0.1：DNS server 与 TUN 地址同为 10.111.0.1，内核 local 表优先，DNS 包不进 TUN fd
   （tun0 只有 tx、无 rx）。改为独立虚拟地址 10.111.0.2 并加独立路由。
2. v0.0.2：`buildReply` 读取 UDP 源端口时越界（只复制了 20 字节 IP 头，
   访问 index 20），每条查询都 `IndexOutOfBoundsException`。复制长度改为 ihl+8。

### 仍未验证

- ROOT 模式的 nftables 规则下发（真机无 root）。
- 长时间稳定性 / 内存 / 耗电。
- 与 FlClash / box_for_magisk 的实际共存。
- release 构建签名。

---

## 以下为 v0.0.1 构建期验证记录（保留）

本文件如实记录**已经真实执行**的验证，以及**尚未验证**的部分。

## 已验证

| 项目 | 方式 | 结果 |
|---|---|---|
| Go 引擎单元测试 | `go test ./...`（suffix / filter / routing / stats / core） | 全部通过 |
| DNS 集成测试 | 启动真实 dnsproxy + 两个假上游，用 miekg/dns 客户端发查询 | 拦截返回 NXDOMAIN；`zero` 模式返回 0.0.0.0；CN/GFW/默认分别命中对应上游；TCP 监听可用；子域名同样被拦截 |
| 真实上游端到端 | `enginecli` 接 223.5.5.5，Python 构造 DNS 报文查询 | `www.baidu.com` / `www.qq.com` 正常解析（3 条应答）；`doubleclick.net` 与 `sub.doubleclick.net` 返回 NXDOMAIN |
| 静态检查 | `go vet ./...` | 无告警 |
| 目标平台编译 | `CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build ./...` | 通过 |
| 引擎 AAR | `gomobile bind -target=android/arm64 -androidapi 26` | 产出 engine.aar（约 4.4 MB），含 `jni/arm64-v8a/libgojni.so` |
| Android APK | `gradle :app:assembleDebug`（AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.5.0） | BUILD SUCCESSFUL，产出 app-debug.apk |
| APK 元数据 | `aapt2 dump badging` | versionName 0.0.1，minSdk 26，targetSdk 37，compileSdk 37 |
| Kotlin 单元测试 | `gradle :app:testDebugUnitTest` | 通过（Kotlin↔Go JSON 字段契约、未知字段容忍） |
| 依赖许可证 | 扫描 Go 模块缓存内 LICENSE 文本 | dnsproxy Apache-2.0；miekg/dns BSD-3；quic-go MIT；x/* BSD 风格；**未发现 GPL 组件** |
| 废弃 API | 构建告警 | 已把 `TabRow` 换为 `PrimaryTabRow`，当前无 deprecation 告警 |

## 尚未验证（务必知悉）

- **未在真机/模拟器上运行过 APK。** 本机无 Android 设备，VPN 模式的 TUN 收发、
  ROOT 模式的 nft 规则下发、前台服务保活、开机自启均只经过代码审查与编译验证。
- **nftables 规则未在真实 Android 内核上执行。** 不同厂商 ROM 的 `nft` 可用性、
  SELinux 策略、`meta skuid` 匹配行为需要真机确认。
- **未做长时间稳定性/内存/耗电测试。** 百万级规则的后缀树内存占用未实测。
- **未验证与 FlClash / box_for_magisk 的实际共存效果**，配置片段依据上游文档编写。
- release 构建未签名验证（`assembleRelease` 需要签名配置）。

## 复现命令

```bash
cd engine-go && go test ./... && go vet ./...
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build ./...
./scripts/build-engine.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```
