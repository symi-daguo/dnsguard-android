# 为什么把这个项目开源（而不是闭源）

## 结论

**开源是正确选择，维持 GPL-3.0 不动。** 不建议转私有仓库。

## 一、同类项目已经很卷（数据：GitHub，2026-12-06）

| 项目 | Star | 形态 |
|---|---|---|
| pi-hole/pi-hole | 62,374 | 树莓派/服务器 DNS 黑洞 |
| AdguardTeam/AdGuardHome | 39,082 | 跨平台 DNS 过滤服务 |
| AdAway/AdAway | 9,714 | Android hosts/VPN 拦截 |
| pass-with-high-score/blockads-android | 2,940 | Android VPN + HTTPS MITM |

DNS 去广告是红海，靠"又一个 DNS 过滤器"收不到钱——用户可免费选 Pi-hole/AdGuard Home。

## 二、DNSGuard 的真实差异化（代码事实，非营销）

1. **引擎编进 APK**：dnsproxy 走 `gomobile bind` 成 AAR，不 exec 外部二进制，
   绕开 Android W^X 限制，单 APK 即可分发（对比 AdGuard Home 需另跑服务）。
2. **Agent API 20 个端点**：AI 可读日志、诊断、补规则、订阅拉取、备份恢复。同类项目没有。
3. **免 root 全屋共享**：VPN 模式即可双监听（本机 5353 + 局域网 5354），路由器指一条 DNS 全屋生效；ROOT 模式为可选加强（nftables 接管 53 端口）。

## 三、为什么不闭源

1. **DNS 层天花板低**：实测与 GitHub 专业 Hook 项目双重证明——视频贴片广告 DNS 去不掉。
   核心卖点缺失，闭源也卖不动。
2. **差异化可被快速复制**：gomobile 打包与 HTTP 本地接口都不是护城河，半年内会被抄。
3. **闭源收益≈0**：没有用户量基础、没有付费渠道、没有运维团队支持商业化。
4. **开源收益实在**：可积累 star/贡献者、可被集成、可反向验证质量、建立组织（symi-daguo）技术声誉。

## 四、GPL-3.0 的现实约束（必须知道）

- GPL-3.0 是**不可撤销**授权：已发布的代码，任何拿到副本的人永久获得 GPL 权利。
- 但本仓库创建于 2026-12-06 02:48（UTC），0 star / 0 fork / 1 commit，**实际传播为零**。
  若确要转私有：删除该 public 仓库 → 新建 private 仓库 → 推送相同代码，技术上干净可行
  （已下载者无法追回，但当前无人下载）。
- 转为私有后**不能**再使用 GPL 代码以外的路径：你自己写的部分归你，但 dnsproxy(Apache-2.0) 等仍须遵其许可。

## 五、建议

- 保持 public + GPL-3.0。
- 用 STAR 数作为唯一验证信号：3 个月内若 < 50 star，说明定位需调整（更可能是"DNS 层产品"本身
  用户需求弱），而非闭源能救。
- 若要商业化，方向不是卖 DNS 过滤，而是卖**运维/托管/企业策略**（API 已经在）。

---
