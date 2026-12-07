# DNSGuard 设计文档（已批准）

日期：2026-12-05 · 状态：已批准并实现 v0.0.1

## 用户选定方向

1. **分发范围**：在 GitHub / F-Droid 公开 APK 与源码。
2. **引擎路线**：用 Apache-2.0 的 `dnsproxy` 通过 gomobile 集成，过滤 / 统计 / UI 自研，
   同时支持免 root 的本机 VPN 模式。
3. **首版范围**：国内外双上游分流 + 局域网对外服务 + 与代理软件共存的自动配置。

## 关键设计决策

| 决策 | 内容 | 理由 |
|---|---|---|
| D1 | root 只用于改 nftables，引擎跑在 App 进程高位端口 | 规避特权端口与 Android 10+ W^X 限制，root 代码面最小 |
| D2 | 分流用内存后缀树 + `DNSContext.CustomUpstreamConfig` | 不叠 ChinaDNS 进程；各组独立缓存；避免把几十万域名塞进上游配置 |
| D3 | 拦截默认返回 NXDOMAIN | 让 App 立即放弃重试，省电省延迟 |
| D4 | 共存做成「探测 + 配置片段生成」 | 不硬抢 53，尊重 Android 单 VPN 槽位限制 |
| D5 | 管理/统计接口只绑 127.0.0.1 | 对外只暴露 DNS |
| D6 | 用 dnsproxy 库而非套壳 AdGuard Home 二进制 | 引擎编进 APK，无 W^X/执行限制；AdGuard Home 是独立服务，打包分发体积与集成成本高 |

## 采纳的默认值（用户未逐项指定，按建议默认执行）

- 规则内存预算目标：150 MB 上限（**尚未实测**，见 VERIFICATION.md）。
- 分流判据：v0.0.1 只用域名列表；「响应 IP 归属校验」防污染增强**延后**。
- VPN 模式 TUN 只截 DNS，不做全流量。
- DoH/DoT **服务端**延后到 v1.1。
- 应用名另起为 DNSGuard，不蹭 AdGuard 品牌。

## 里程碑

- M0 技术验证：gomobile + dnsproxy 接入点、nft 重定向、许可证扫描、后缀树内存实测
- M1 引擎 MVP：过滤 / 分流 / 统计 / 订阅
- M2 双模式接入：VPN / ROOT / 保活 / 开机自启
- M3 UI 与共存向导
- M4 发布打磨：F-Droid 元数据、CI、签名、文档

**v0.0.1 实际完成**：M0 的编译与许可证部分、M1 全部、M2/M3 的代码实现与编译验证。
真机验证与内存实测未完成。

## 后续待办

- 真机验证 VPN TUN 收发与 nft 规则（含厂商 ROM 差异）
- 引擎脱离 App 进程独立常驻（root 独立进程）
- 查询日志持久化
- 响应 IP 归属校验（防污染）
- DoH/DoT 服务端 + 出门回连
- armv7 架构支持
- F-Droid 元数据与可复现构建

---



### 优酷 DNS 去广告最佳方案（2026-12-07 联网核对 + 真机验证）

联网核对社区最新实战（tech.juan-cool.com 2026-07、smzdm 2026 实测）后，确认最优解是
**精确广告域名拦截 + 播放域名保护**，而不是无限加规则：

| 类别 | 域名 | 处理 |
|---|---|---|
| 放心拦 | `yk-ssp.ad.youku.com`、`ykad-data.youku.com`、`adx-core.youku.com`、`mmstat.com`、`qzs.gdtimg.com`、穿山甲/广点通/百度 mobads | block（我们已覆盖） |
| **必须放行** | `cibntv.net`（valipl.cp31 视频流）、`youku.com`、`alicdn.com`、`alibabadns.com`/`tbcache.com`/`alikunlun.com`（HTTPDNS 调度域） | allow/blocklist 里移除（v1.0.1 已移除误伤的 5 条 cibntv） |
| 拦了也无效 | 开屏素材、贴片视频流 | 走同域 CDN，DNS 看不见——开屏 3/3 次仍出现，贴片仍在 |

**为什么"我们的规则拦了广告但用户仍看到广告"**：拦掉的是广告 SDK 上报和统计域名
（实测优酷启动 19 次拦截），广告素材本身走 alicdn/youku 同域，位置保留、画面照播。
社区共识："DNS 拦开屏广告后位置不会消失，只留空框"；部分 Gian 素材连空框都不消失。

**结论**：对优酷，DNS 层最佳方案已做到（精确拦广告域名 + 保护播放 CDN + 默认上游兜底），
剩余开屏/贴片属内容层，需 LSPosed Hook 或平台会员。用户若期望"打开优酷完全无广告"，
DNSGuard 做不到——这不是配置问题，是技术边界。


### 开屏广告：无障碍自动点击方案（2026-12-07 调研 + 实现状态）

联网核对 GKD（gkd-kit/gkd，45.9k★，GPL-3.0）：其"全局开屏规则"是
`[text*="跳过"][text.length<10][visibleToUser=true]`，免 root，靠 AccessibilityService 自动点跳过。

**真机取证**：优酷开屏按钮在无障碍树里确实可见：
`text="跳过广告" resource-id=com.youku.phone:id/splash_ad_txt_skip bounds=[1036,146][1192,227]`，
`clickable=false`（但可向上找可点击父节点 performAction(ACTION_CLICK)）。说明机制上可行。

**我们已实现（1.0.2）**：`accessibility/SplashSkipService.kt` + `Scopes.kt` + 设置页开关 +
`GET/POST /splash-skip` API；仅对优酷/腾讯/爱奇艺生效，本地存储、不联网、不采集屏幕内容。

**真机验证未通过（如实记录）**：MIUI 上服务能连上、能收到 `com.youku.phone` 的
WINDOW_CONTENT_CHANGED 事件，但 3 次冷启动仅 1 次没有开屏按钮（其余 2 次仍在），
未出现成功点击日志。诊断发现 `rootInActiveWindow` 在 App 快速切换时仍指向 DNSGuard 自身
（日志显示"全真派专属/引擎未运行"等自家 UI）；改用 `event.source` 后仍未稳定命中。
按工程纪律停止继续盲改（已迭代 5 轮）。

**结论**：开屏跳过的方向正确（GKD 证明可行、按钮节点可见），但当前实现在 MIUI 上未达可用状态。
用户若要开屏跳过，现阶段用 GKD 现成方案更可靠；DNSGuard 的这项功能标记为实验性，
不作为已验证能力对外承诺。视频贴片仍属内容层，无障碍与 DNS 均无法去除。

## 最终折中方案（v0.0.14 定稿）

把三轮调研（工具链 / 贴片 / OpenWrt 旁路由）收敛成一个可执行结论：

### 1. 产品定位（不做什么比做什么更重要）
DNSGuard 是 **DNS 层去广告 + Agent 自维护** 的开源免费工具，不是通用去广告器。
- 做：广告/追踪/恶意域名拦截、国内/国外分流与缓存、手机本地 VPN、局域网共享、白名单、统计、Agent API。
- 不做：视频贴片、同域信息流广告、页面元素隐藏、JS 注入——这些属内容层，
  真机 + GitHub 专业项目（video-lsposed 六次尝试）双证据证明 DNS 层做不到。

### 2. 三端互补（这是最折中的架构）
```
手机端 DNSGuard APK  → 本机 VPN + Agent API + 随身（含移动数据）
家庭 Docker 旁路由    → AGH 单容器 / AGH+mosdns，全屋免 root 共享（COEXISTENCE.md 场景五）
Agent（任意 AI）      → /logs 分析漏拦域名 → /rules/append 注入 → /backup 备份
```
APK 与旁路由用同一份规则（Agent API 导出/导入），职责分离不重叠。
ROOT 共享作为可选高级路径保留，不作为默认要求。

### 3. 数据不丢的保证
- 所有配置/规则在 DataStore（`dnsguard_settings.preferences_pb`），覆盖安装/OTA 不丢，只有卸载才清。
- v0.0.14 新增 `/backup` + `/restore`，升级前导出、升级后恢复，形成显式保险。
- 真机验证：写入标记→覆盖安装→标记仍在；restore 完整回灌。

### 4. 为什么这是"最折中"
- 不追求贴片（做不到），不放弃 DNS 能做到的大头（实测 186 次拦截）；
- 不要求 root（旁路由替代），也不排斥 root（高级用户可选）；
- 不让用户手动维护规则（Agent 闭环自动注入），也不把决策权交给 Agent（备份可回滚）。

## UI/UX 设计系统（v0.0.11，去广告 Liquid Glass）

设计由 `ui-ux-pro-max` 技能生成的设计系统驱动，以 Apple Liquid Glass 的
「自适应半透明 + 折射高光」为核心，结合「大锅」黑金品牌。

### 品牌
- **对外名称**：APK launcher label = **去广告**；启动图标 = 金色立体「去广告」三字铺满居中（无圆圈）；英文标识保留 **DNSGuard**（包名/通知/副标题）。
- **内部品牌**：顶部保持 **全真派专属** + `DAGUO · DNSGUARD`，App 内不放重复 Logo 图片。
- Logo（v0.0.9）：代码绘制的**铺满方形**图标，无圆圈无边框；深墨蓝渐变底，拼音 `DAGUO` 金色立体字与中文「大锅」**视觉同大**、上下堆叠、整体水平垂直居中，体积适中。首页品牌区用 `drawable/logo_brand.png`（普通 PNG，非 adaptive-icon XML，避免 painterResource 崩溃）。
  生成脚本 `tools/make_logo.py`，输出各密度 mipmap 与自适应图标前景。

### 设计 Token
| 类别 | 值 |
|---|---|
| 背景 | 铺满全屏的垂直渐变 `#0E1626 → #060B14` + 三层 anchored **椭圆**光斑（呼应椭圆/方形 Logo），单层 drawBehind 绘制，**无断层** |
| 玻璃层 | 白色 8% + 顶边高光渐变 + 1dp 半透明白描边 |
| 主文字 | `#F5F1E8`，次级 `#A8B4C8` |
| 品牌金 | `#D6A856`，亮金 `#F2D9A0` |
| 状态色 | 绿 `#4FD1A5`、红 `#E8756A`、青 `#5BC8E8` |
| 圆角 | 24 / 16 / 12dp |
| 间距 | 4 / 8 / 16 / 24 / 32dp（严格按档） |

### 字体与图标（开源免费）
- 字体：系统 `Roboto`（Apache-2.0）+ `Noto Sans CJK`（OFL），Android 自带，不打包字体文件。
- 图标：Material Icons Extended（Apache-2.0），全部矢量，**不使用 emoji**。

### 布局与响应式
- 手机竖屏（<720dp）：单列，顶部品牌 → 4 Tab → 启动/停止 → 内容。
- 平板/横屏（>=720dp）：左侧竖向 Rail + 右侧内容，最大 920dp。
- TV 横屏（>=1280dp 且高度<900dp）：1180dp 宽布局，Rail 200dp；
  Manifest 声明 LEANBACK_LAUNCHER 与 `android:banner`，touchscreen/leanback 均 optional。

### 交互与无障碍
- 遥控器：所有操作元素 `focusable` + Enter/D-Pad Center/Space + 金色焦点环；
  进入界面自动聚焦「启动引擎」。
- 状态：空态「暂无查询记录」、加载态（按钮禁用）、错误态（`state.message`）。
- 对比度正文 >4.5:1；仅 300ms 级颜色/缩放过渡，无循环动画。


### 视频贴片广告技术方案研究（2026-12-06 联网 + GitHub 实测结论）

用户质疑"应用叫去广告却去不掉贴片"成立，遂穷尽联网搜索与真机实测，给出四条路径的决策证据：

| 路径 | 原理 | 落地成本 | 2026 真机结论 |
|---|---|---|---|
| A. DNS 拦广告段 CDN 子域 | GitHub HBO-Ads / 优酷老规则（`vali-*.cp31.ott.cibntv.net`），广告段请求失败播放器跳过 | 低（加规则） | **失效**：当前优酷贴片改走 `player-gw-tsl.youku.com` / `xpgw-tel-xcdn.youku.com` 等播放网关，与正片同域；实测加了 16 条社区规则后贴片仍播 108 秒，且这些域名零请求 |
| B. HTTPS MITM + 改播放 API JSON | 解密 `ups.youku.com` 响应删/改名 `ad` 字段（爱码网/Stash 脚本验证有效） | 极高：userspace TCP/IP stack（gVisor netstack）+ CA 证书安装 + 按 App MITM，参考 BlockAds 的 19MB tunnel.aar | **非 root 手机走不通**：Android 7+ 默认只信任系统 CA，用户 CA 不被高 targetSdk App 信任；优酷还有证书固定。必须 root 装系统 CA |
| C. LSPosed Hook 播放器/广告组件 | Hook Activity、跳过贴片 | 高：需 root + Xposed 框架 | 有效，但必须 root，普通用户门槛高 |
| D. 无障碍自动点"跳过" | AccessibilityService 点击跳过按钮 | 中 | **无效**：当前优酷贴片无跳过控件（SurfaceView 自绘、非会员必须等 108 秒） |

**决定性约束**：Android 7+ 默认只信任系统 CA，用户安装的 CA 对高 targetSdk App 无效；商业视频 App 普遍启用证书固定。因此免 root 手机上不存在纯软件手段去掉 App 内视频贴片——这是 Android 安全模型 + 平台商业对抗的硬边界，不是实现缺陷。

**Shizuku 及同类方案专项核查（2026-12-06 实测）**：

| 方案 | 权限本质 | 能否去贴片 | 证据 |
|---|---|---|---|
| Shizuku（ADB 模式） | shell uid(2000) + SELinux enforcing，不修改系统分区 | **不能**：装不了系统 CA，实测 shell 对 `/system/etc/security/cacerts` 执行 `touch` 返回 `Read-only file system` | 本机实测 + Shizuku 官方 "ADB permissions are limited" |
| Shizuku（root 模式） | root | 能，但前提是设备已 root，此时直接用 Magisk 即可 | Shizuku README |
| 用户 CA + MITM | 用户信任区 | **不能**：静态解析优酷 11.2.25 `network_security_config.xml`，`src="user"` 仅存在于 `debug-overrides`，base-config 无用户 CA；targetSdk=36 | aapt dump xmltree 实测 |
| ReVanced / Morphe 重打包目标 App | 改优酷 APK 本身（不是我们的 App） | 能去贴片，但优酷有 native 加固壳、重打包易失败；账号风控与 ToS 风险；用户得装修改版优酷 | 行业实测（青橘社区：加固壳必败） |

**GitHub 开源去贴片项目实测调研（2026-12-06，开源免费前提放开 root 约束）**：

用户指出"不考虑商用、开源免费"，于是松开免 root 前提，把 GitHub 上成熟开源项目逐一拉源码核对：

| 项目 | 路线 |  License | 对贴片的真实能力 |
|---|---|---|---|
| `2909272751/video-lsposed`（视频精简，2026-10 活跃） | LSPosed Hook，14k 行 Java，优酷规则独立 `YoukuRules.java` | Apache-2.0，可 fork | **腾讯视频 9.04.51 前贴已解决**（`play_strategy`/`hls_midroll` 源头掐断，有对照臂因果证据）；**优酷 11.2.x 前贴明确"未解决"**——作者连做六次尝试（AdConfig 开关、EventBus、广告位开关等）全部 0 命中，结论：优酷前贴素材由快手联盟在进入播放页前预取/预渲染，不是可拦截点；爱奇艺前贴也未解决 |
| `Ccmra404/AdBlock-Pro-next` | Root 模块 + AdGuard Home 规则 | 开源 | DNS 层，同我们边界 |
| `pass-with-high-score/blockads-android` | gVisor netstack + HTTPS MITM | GPL-3.0 | 需系统 CA，非 root 无效 |
| ReVanced / Morphe | 重打包目标 App | 开源 | 改的是目标 App 不是 DNSGuard |

**这对我们的意义**：
1. 连专业 LSPosed Hook 项目都对**优酷/爱奇艺前贴**失败，证明这不是 DNS 选型问题，是当前行业级难题。
2. 腾讯视频前贴能被 Hook 解决，说明"贴片"不是绝对无解——但解法在**目标 App 进程内 Hook**，
   不在 DNS 层，且要求 root + LSPosed。
3. 把这些 Hook 能力塞进 DNSGuard 需要：DNSGuard 变成 LSPosed 模块（引入 xposed API）、
   要求用户 root + 装 LSPosed + 重启，且只能解决腾讯视频，优酷仍不行。
   这是产品形态的根本改变，且解决不了用户当前实测的优酷场景。

**结论**：Shizuku 给的是"调用系统 API 的通道"，不是"写系统分区的能力"，不改变任何边界。
免 root 前提下 DNSGuard 无论用不用 Shizuku 都去不掉视频贴片。能去贴片的只有：
① root + Xposed Hook；② root + 系统 CA + MITM；③ 重打包目标 App（有风险）；④ 平台官方会员。

**权威佐证**：NextDNS 官方帮助明确"DNS 无法区分同域名的广告与正片"；Pi-hole 2025 指南同样承认 YouTube 贴片需浏览器扩展/替代客户端。这是行业物理边界，不是实现缺陷。

**我们的决策**：不把 DNS 产品伪装成能去贴片。保留并强化真正有效的部分——广告 SDK/追踪/恶意域名拦截（实测 186 拦截/393 查询）、局域网共享、白名单、统计。贴片广告如需处理，走 B 路另立专项（复用 GPL-3.0 的 BlockAds tunnel.aar），不在本版本仓促集成。

### OpenWrt 拓扑能力映射（v0.0.12）

截图拓扑 `OpenWrt + ChinaDNS-NG + 双 AdGuard Home` 的 5 个核心能力，APK 已逐一对应：

| 拓扑组件 | 能力 | APK 对应实现 | 状态 |
|---|---|---|---|
| ChinaDNS-NG | 国内/国外 DNS 分流 | `routing.Router`：GFW 列表优先于 CN，未命中走默认组 | 已有 |
| Dnsmasq :53 | 53 端口接管 | ROOT 模式 nft 重定向 / VPN 模式 TUN，引擎 5353 | 已有 |
| AdGuard Home ① :5334 | 国内域名过滤 + 缓存 | `cnCustom` 独立上游缓存（4MB/TTL 60-3600s） | 已有 |
| AdGuard Home ② :5335 | 国外域名过滤 + 缓存 | `gfwCustom` 独立上游缓存，DoH 上游 | 已有 |
| 国内/国外上游 | 分组上游 + 故障转移 | `cnUpstreams` / `gfwUpstreams` / `defaultUpstreams` / `fallbacks` | 已有 |
| 客户端管理 | 按设备统计 | `ClientStat` + 仪表盘客户端排行 | 已有 |

差异：拓扑是两台 AdGuard Home 双实例，APK 用单引擎双上游缓存组实现同等效果，
资源占用更低（PSS 80MB）。拓扑是 OpenWrt 主路由服务全屋，APK 在手机端，
共享需 ROOT + 局域网开关（见 COEXISTENCE.md 场景四）。

### 对标 AdBlocker Pro 的功能取舍（v0.0.11）
联网核对 AdGuard Home / Pi-hole 与截图中的 Safari 内容拦截器后，按第一性原理拆解：

| 截图功能 | DNS 层可落地 | 处理 |
|---|---|---|
| 拦截广告和跟踪 | 是 | 已有 33 条内置规则 + 抓包补强 |
| 安全上网（恶意/钓鱼） | 是（订阅列表） | Skill 指引订阅 AdGuard / StevenBlack 列表 |
| 自定义网站规则 / 白名单 | 是（引擎原生 `@@`） | 规则页加白名单输入框，一键放行误杀域名 |
| 家庭共享 | 是（ROOT + 局域网） | 已有，Skill 有完整部署指南 |
| 统计 / 客户端排行 | 是 | 已有仪表盘 |
| 画中画 / 阅读器 / JS 屏蔽 / Cookie 提示 / 同域名贴片 | 否（内容层） | 明确不做，Skill 写明边界 |

### 卡片居中（v0.0.10）
- Tab 卡：`heightIn(min=72dp)` + `verticalArrangement=Center`，图标与文字整体垂直居中。
- 指标卡：`heightIn(min=92dp)` + `verticalArrangement=Center`，标签与数字垂直居中。
- 操作卡（MiniAction）：`heightIn(min=48dp)` + Row `CenterVertically`，图标文字居中。

### 输入框规范（v0.0.9）
- 单行字段（订阅 URL / 国外上游 / 拦截响应）：`singleLine=true`、`minLines=1`、固定高度 56dp、
  文字垂直居中，label 与内容对齐，字号 13sp / 行高 20sp。
- 多行字段（拦截规则等）：保留 `minLines`，顶部对齐，不强制居中。

### 一页完整
仪表盘在 1280×2772 与横屏下均一屏显示：4 指标卡 + 2 操作 + 路由 + 客户端 +
共存摘要（默认收起一行，轻触展开）。`verticalScroll` 仅作极端小屏兜底。

## AI Agent 本地接口（v0.0.8 追加）

- 仅绑定 `127.0.0.1:18553`，不监听外网；前台服务保活，App 启动时按用户配置自动恢复。
- Token 24 字节随机生成，存 App 私有 SharedPreferences，**不硬编码、不写日志、不进仓库**；
  设置页可显示、复制、随时更换。服务端每次请求实时读 Token，更换即时生效、旧值立即 401。
- 接口：`/health`、`/status`、`/logs`（最近 200 条）、`/rules`（GET/POST）、`/diagnose`。
- 配套 `docs/AGENT-SKILL.md` 可直接复制给任意 Agent，含标准排障流程与安全约束
  （只访问 127.0.0.1、不删规则只追加、视频 CDN 不拦、隐私域名不输出）。
- 电脑侧通过 `adb forward tcp:18553 tcp:18553` 调用。

内容由 AI 生成
