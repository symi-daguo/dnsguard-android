# 与代理软件 / 路由器共存

## 核心原则

DNSGuard 的 ROOT 模式**只把 53 端口重定向到高位端口**，引擎本身不需要 root。
与代理共存时，优先让代理把 DNS 上游指向 DNSGuard，而不是两者都抢 53。

## 场景一：代理应用（FlClash / NekoBox / v2rayNG）

Android 同时只允许一个 VPN 服务。DNSGuard 的 VPN 模式会与代理互斥。

推荐：DNSGuard 用 ROOT 模式，代理应用里把 DNS 覆写为：

```yaml
dns:
  enable: true
  default-nameserver:
    - 223.5.5.5
  nameserver:
    - 127.0.0.1:5353
```

## 场景二：代理模块（box_for_magisk / akashaProxy）

建议关闭 DNSGuard 的本机 53 重定向，只保留高位端口监听，由代理模块上游指过来：

```yaml
nameserver:
  - 127.0.0.1:5353
default-nameserver:
  - 223.5.5.5
```

## 场景三：OpenWrt 主路由 + 手机做 DNS

把全屋 DNS 指向手机（假设手机内网 IP 为 192.168.1.50）：

```bash
uci set dhcp.@dnsmasq[0].noresolv='1'
uci add_list dhcp.@dnsmasq[0].server='192.168.1.50'
uci commit dhcp
/etc/init.d/dnsmasq restart
```

并在路由器上劫持 LAN 的 53 端口，防止设备手动填公共 DNS 绕过。


## 场景四：一台手机启动，全局域网共用（v0.0.9 修复）

**结论：可以，但有前提。** 满足以下条件时，一台装了 DNSGuard 的手机可服务整个局域网：

1. 手机必须 **ROOT**（nftables 重定向 53 → 引擎需要 root）。无 root 只能用 VPN 模式，
   VPN 只保护本机、不共享。
2. 在设置页选 **ROOT 模式** 并打开 **「对局域网提供服务」**。
3. 让局域网设备的 DNS 指向这台手机的局域网 IP（两种方式任选）：
   - 方式 A：手机开热点，设备连热点，DNS 手动设成手机网关 IP；
   - 方式 B：路由器 DHCP 把 DNS 下发为手机 IP（见场景三 OpenWrt 配置）。
4. 关闭所有设备的「私人 DNS / 安全 DNS / 内置 DoH」，否则绕过本地过滤。

**技术栈与数据流（已采用的方案）：**

```
设备 DNS 查询 -> 手机 IP:53 -> nft prerouting redirect -> 0.0.0.0:5353 引擎
                                                          -> 过滤/分流 -> 上游
引擎自身上游查询 -> nft output 链按 App UID 放行 -> 不被自己的 redirect 回环
```

**v0.0.9 关键修复**：此前引擎无论是否共享都绑 `127.0.0.1`，局域网重定向过来的包
到不了本机回环地址，导致共享实际不可用。现在 `ROOT + 局域网服务` 时引擎绑
`0.0.0.0:port`，其余情况仍绑 `127.0.0.1`（最小暴露面）。AI 调试 API 始终只绑
`127.0.0.1:18553`，不随局域网服务对外暴露。

**安全提示**：绑 0.0.0.0 意味着同网段任何设备都能查询该 DNS。请只在可信局域网
（自家 WiFi / 手机热点）开启，不要在公共 WiFi 开启。

**验证边界**：当前测试机无 ROOT 且无 `nft`，无法真机跑通重定向；以上为代码级
实现与拓扑确认，已在文档如实记录，需在有 root 的设备上做最终联调。


## 场景五：Docker 旁路由 / 精简 DNS 网关（v0.0.13 调研，2026-12-06）

用户提出："OpenWrt 里就可以，为何不 Docker 部署 OpenWrt 当旁路由、重构一套精简方案？"
逐项核对后给出结论——**思路对了一半，需要纠正一个关键前提**。

### 先纠正："OpenWrt 能去广告" ≠ "OpenWrt 能去视频贴片"

截图拓扑 `ChinaDNS-NG + Dnsmasq + 双 AdGuard Home` **全部是 DNS 层组件**，没有贴片过滤能力：

- 值得买 2026 实测文（post.smzdm.com/p/a6zdqr2z）明确列出 DNS 拦不住的四类：
  **广告与内容共用域名**（拦广告=拦正片）、加密 DNS 绕过、IP 直连/HTTPDNS、黑名单滞后；
  结论原文："视频贴片广告部分能拦，信息流里和内容同域名的广告没戏"。
- 我们真机实测（v0.0.11/v0.0.12）：优酷贴片走 `player-gw-tsl.youku.com` 等播放网关，
  与正片同域，DNS 拦不到；拦广告 SDK 域名虽有效（186 次拦截），但贴片视频照播。
- NextDNS 官方、Pi-hole 2025 指南同样承认 DNS 无法区分同域广告与正片。

**所以 OpenWrt 拓扑并不比 DNSGuard APK 强**：同样的输入（DNS 查询）、同样的规则、
同样的能力边界。所谓"全家无广告"指开屏/弹窗/追踪器，不是视频贴片。

### 旁路由方案真正的价值：解决 APK 共享必须 ROOT 的痛点

我们 APK 的局域网共享（场景四）要 ROOT + nft 重定向 53，门槛高。而旁路由是**标准网络位置**：

```
设备 -> 网关/DNS 指向旁路由 IP（如 192.168.1.2）-> 旁路由 DNS 过滤/分流 -> 上游
```

无需手机 root、无需 nft、一台设备（Mac/NAS/小主机）服务全屋。
Docker 部署 OpenWrt 旁路由是成熟方案（macvlan + --privileged + 关 DHCP + 设备网关指向它），
Mac arm64 可用 `buddyfly/openwrt-aarch64` 等镜像，本机 Docker 27.4.1 已具备条件。

### 最佳精简技术栈（不要完整 OpenWrt）

社区复盘（CSDN 家庭网络 DNS 篇）实证：**双 AdGuard Home + Dnsmasq 过于繁琐，
单 AGH 直接代理 53 即可，dnsmasq 可卸载**。截图里的拓扑可以精简成单容器：

**方案 A（最简，推荐给性价比优先）**：单容器 `AdGuard Home`
```bash
docker run -d --name adguardhome --network host   -v /opt/adguard/conf:/opt/adguardhome/conf   -v /opt/adguard/work:/opt/adguardhome/work   adguard/adguardhome
# 管理口 3000 初始化，DNS 监听 53；局域网设备 DNS 指向本机 IP
# 订阅：anti-ad.net/easylist.txt + AdGuard DNS filter
```
一台容器完成：广告/追踪/恶意域名过滤 + 缓存 + 查询日志 + 按设备统计。

**方案 B（要国内外分流）**：`AdGuard Home :53 → mosdns :5335 → 上游`
- AGH 负责过滤+缓存+统计（图上两个 AGH 合为一个）
- mosdns 单进程负责 ChinaDNS-NG 的分流（国内直连 / 国外 DoH）
- 去掉 ChinaDNS-NG 和第二个 AGH，少两个组件

**方案 C（一个容器搞定分流+过滤+缓存）**：`jasonxtt/mosdns` 魔改版（GPL，
自带分流规则 + WebUI + FakeIP），Docker 一行起。

### 与 DNSGuard APK 的关系（最佳组合）

两者是**互补而非替代**：
- **APK**：装在手机上，VPN 模式保护本机（含移动数据场景），AI API + Agent 闭环，
  白名单快捷入口，随身带走。
- **旁路由（Docker）**：固定在家，服务全屋设备（电视/盒子/家人手机），无需 root。

配置建议：APK 在手机本地跑 VPN；家里路由器 DHCP 把 DNS 指向旁路由；
两边用同一份规则（通过 Agent API 导出/导入），避免两套规则漂移。

### 边界重申（必须如实告知）

旁路由和 APK 都**去不掉优酷/爱奇艺视频贴片**——这是 DNS 层物理上限，
部署形态（旁路由/主路由/手机 VPN）不改变它。要去掉贴片仍需 root + Hook 或平台会员。
旁路由的价值是"全家 DNS 层防护 + 无需 root 共享"，不是"贴片克星"。

## 必须关闭的绕过开关

- 系统「私人 DNS」（DoT）——否则本地过滤完全失效。
- 浏览器「安全 DNS」/ 内置 DoH。
- 应用自带的 DoH / DoQ（DNS 层无法拦截，需要代理侧规则）。

## 回环豁免

ROOT 模式在 output 链里豁免了 DNSGuard 自身的 UID。
否则引擎发往上游 53 端口的查询会被重定向回自己，形成死循环。
