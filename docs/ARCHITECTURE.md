# 架构

## 分层

```
┌──────────────────────────────────────────────┐
│ UI 层  Kotlin + Jetpack Compose (Material 3) │
│ 仪表盘 / 查询日志 / 规则订阅 / 设置 / 共存顾问│
└──────────────────┬───────────────────────────┘
                   │ gomobile bind (JNI)
┌──────────────────┴───────────────────────────┐
│ Go 引擎  libgojni.so                          │
│  filter   规则解析 + 后缀树匹配               │
│  routing  国内/国外判定（gfw 优先）           │
│  stats    计数 + 环形缓冲 + 客户端聚合        │
│  core     dnsproxy.Proxy + RequestHandler     │
└──────────────────┬───────────────────────────┘
                   │
┌──────────────────┴───────────────────────────┐
│ 平台接入层                                    │
│ A 免root: VpnService + DNS-only TUN           │
│ B root:   libsu + nftables 53 → 5353          │
│ 前台服务 / 开机广播 / 15s 看门狗              │
└──────────────────────────────────────────────┘
```

## 请求处理流程

`core.Engine` 实现 `proxy.Handler`，挂在 `proxy.Config.RequestHandler` 上：

1. 取出 `dctx.Req.Question[0]`，规范化域名。
2. `filter.Matcher.Match`：
   - `$important` 黑名单 > 白名单 > 普通黑名单。
   - 命中拦截 → 直接构造 NXDOMAIN（或 0.0.0.0）响应，记统计，返回。
3. `routing.Router.Route`：gfw 列表 → GFW；cn 列表 → CN；否则 Default。
4. 按路由结果设置 `dctx.CustomUpstreamConfig`（国内组 / 国外组，各自独立缓存）。
5. 调用 `p.Resolve(ctx, dctx)` 走 dnsproxy 原生解析、缓存、fallback。
6. 从 `dctx.Upstream` 与 `dctx.QueryStatistics()` 取上游地址与缓存命中，写入统计。

**关键点**：分流不需要第二个代理进程，也不需要 ChinaDNS-NG。
`DNSContext.CustomUpstreamConfig` 是 dnsproxy 官方支持的按请求覆盖上游的机制。

## 为什么 root 只用于防火墙

- 引擎跑在 App 进程（普通 UID），监听高位端口 5353 → 不需要特权端口，也不需要 exec 外部二进制。
- 因此规避了 Android 10+ 的 W^X 限制（应用数据目录不可执行）。
- root 代码面只有 nftables 规则，容易审计、幂等清理。
- 代价：App 进程被杀引擎就停 → 用前台服务 + 看门狗兜底。
  「引擎脱离 App 进程独立常驻」列为后续增强。

## 回环豁免

引擎自身向上游 53 端口发起的查询必须豁免，否则会被 nft 重定向回自己。
实现：output 链首条规则 `meta skuid <app uid> accept`。

## 目录结构

```
engine-go/
  suffix/    域名后缀树（发布后不可变，引擎原子替换）
  filter/    规则解析与匹配
  routing/   分流判定
  stats/     统计
  core/      dnsproxy 接线 + Handler
  mobile/    gomobile 导出面（仅 string/int/bool/error）
  cmd/enginecli/  桌面调试 CLI
app/src/main/java/io/github/dnsguard/
  data/      模型 + DataStore 设置
  engine/    EngineController（JSON 编解码）
  service/   EngineService / BootReceiver
  vpn/       DnsVpnService
  root/      RootGateway
  coexist/   CoexistAdvisor
  ui/        MainViewModel
  MainActivity.kt
```

## 持久化与备份

三层存储，各管一件事，互不覆盖：

| 存储 | 内容 | 写入频率 |
|---|---|---|
| DataStore | 规则、分流列表、引擎配置、模式、端口、自启、局域网开关 | 用户改动时 |
| SharedPreferences | Agent API Token、订阅源 URL、规则订阅上次拉取时间、上次自动备份时间 | 变更时 |
| `files/backups/*.json` | 每日自动备份（最多 3 份，约 6.5 MB） | 每 24 小时最多一次 |

**查询日志不落盘**：`stats.Collector` 是内存环形缓冲（容量由 `ringCapacity` 决定，默认 2000 条），
计数为进程内累计。这样做的原因是避免在高频查询下反复擦写闪存；代价是重启后日志与计数归零，
而**配置与规则不会丢**（见上表）。

**备份写入方式**：先写 `*.json.tmp`，`rename` 成功后才算完成。断电或进程被杀只会留下一个
临时文件，不会产生半截备份。`BackupManager.prune()` 在每次写入后删除超出上限的旧文件。

**恢复语义**：`/restore` 逐字段应用并返回 `applied` 列表；随后按恢复后的 `lanServe` 重建监听
（`127.0.0.1:5353` + `0.0.0.0:5354`）并重启引擎，否则会出现"设置已开但监听丢失"的静默状态。

## 线程与并发

- `suffix.Set` 非并发安全；引擎构建完成后通过 `atomic.Pointer` 发布，读者只见完整快照。
- `stats.Collector` 内部互斥，可并发写入。
- `mobile` 包用全局互斥保护引擎生命周期。
