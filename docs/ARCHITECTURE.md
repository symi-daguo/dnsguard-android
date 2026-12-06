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

## 线程与并发

- `suffix.Set` 非并发安全；引擎构建完成后通过 `atomic.Pointer` 发布，读者只见完整快照。
- `stats.Collector` 内部互斥，可并发写入。
- `mobile` 包用全局互斥保护引擎生命周期。
