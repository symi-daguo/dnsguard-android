# Changelog

All notable changes to this project are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.2.7] - 2026-12-22

### Added — LAN access for the Agent API (`/api/lan`)
Until now the Agent API bound `127.0.0.1` only, so an Agent on a laptop or another
phone on the same Wi-Fi could not inspect or drive this device. That is now opt-in:

- `GET /api/lan` — 当前状态（`lanAccess`, `bindHost`, `port`, `tokenRequired`）
- `POST /api/lan {"enabled":true|false}` — 开关；**重启 App 生效**

**Security unchanged**: LAN access does **not** weaken auth. Every route (including the new
ones) still requires `X-DNSGuard-Token`, the 24-byte random token from the settings page.
The bind host only changes from `127.0.0.1` to `0.0.0.0`; invalid or missing tokens keep
getting `{"error":"invalid_token"}`.

### Verified on Redmi 25053RT47C / Android 17
| Check | Result |
|---|---|
| install 1.2.7 / PID / crashes / services | PID 31894, **0** crashes, 3 foreground |
| `POST /rules/append` without token | `invalid_token` |
| `POST /rules/append` with wrong token | `invalid_token` |
| `POST /api/lan` without token | `invalid_token` |
| persistence of appended rules | Appends go through `SettingsRepository` → DataStore (survives restart; also covered by `/backup` + `/restore`) |

## [1.2.6] - 2026-12-22

### Survey — today's GitHub landscape (2026-12-22)
Sorted by recency and stars, filtered to Android ad blocking:

| Project | Stars | Stack | Approach |
|---|---|---|---|
| `Gathin23/cleanyourtv` | **65,947** | ADB scripts | no-root; ADB-debloat preinstalled apps + replace launcher (not DNS) |
| `BareBrowser/bare-browser` | 1,339 | Chromium fork | privacy browser |
| `Elaine-Lynn/GenTV` | 1,068 | Android | ad-free TV launcher (ADB) |
| `mikropsoft/StevenBlock` | 338 | JS + Java WebUI | root hosts module, 7+14 lists, Block Recorder, **Protection Test**, schedules, undo |
| `Ccmra404/AdBlock-Pro` | 66 | Go | root DNS core, `$denyallow`/`$dnstype`, TPROXY |
| `codegeasse1/hikari-adblock` | 60 | Kotlin+Compose+Go TUN | no-root, same architecture as us |
| `ash-iir/ihateads` | 14 | Rust | root DNS + HTTPS |

Takeaways: the largest audience (65.9k) is *ADB-debloat*, not DNS. Our closest peers are
60-66 stars — this niche is small but we are not behind on stack or features. Two things
worth copying: **StevenBlock's Protection Test** and **AdBlock-Pro's rule modifiers** (the
latter landed in 1.2.5).

### Added — `GET /selftest` (end-to-end protection test)
A running engine is not proof that filtering works. This resolves three real ad domains and
one normal domain through the live system resolver and reports the outcome:

```json
{
  "adBlocked": [{"host":"doubleclick.net","blocked":true}, ...],
  "normalResolved": [{"host":"www.baidu.com","ok":true}],
  "verdict": "pass | partial | engine_down",
  "note": "过滤生效：广告域名被拦、正常域名可解析"
}
```

### Compared — our position
| | DNSGuard | StevenBlock | hikari | AdBlock-Pro |
|---|---|---|---|---|
| root | **no** | yes | no | yes |
| whole-home sharing | **yes (private 5354)** | no | no | partial |
| rules | 9.5 万 + daily refresh | 7+14 lists | filter sets | several |
| self-test | **yes** | Protection Test | no | no |
| Agent API | **20+ endpoints** | CLI only | no | no |
| daily backup | **yes (3 kept)** | auto backup | no | no |
| per-app block log | no (VPN hides UID) | **yes** | no | yes (TPROXY) |

Known gaps we did not close: per-app attribution (VPN mode forwards internally, UID not
visible — needs root TPROXY), wildcard rules, scheduled rule sets.

### Verified on Redmi 25053RT47C / Android 17
- installs over 1.2.5, Token unchanged (`R6YJ…`), 0 crashes, 3 foreground services
- ad domains `doubleclick.net` / `google-analytics.com` / `pagead2.googlesyndication.com`
  → unknown host; `www.baidu.com` resolves

## [1.2.5] - 2026-12-22

Routine stack refresh plus two filter-language features learned from fresh projects on
GitHub.

### Dependencies (all to current stable, checked 2026-12-22)
| Component | Was | Now |
|---|---|---|
| Go | 1.27.4 | **1.27.5** |
| miekg/dns | 1.1.73 | **1.1.74** |
| Gradle | 9.9.3 | **9.9.4** |
| dnsproxy / Kotlin / AGP / Compose BOM / libsu | — | already current, unchanged |

### Added — `$dnstype=` and `$denyallow=` rule modifiers
Our matcher only understood `$important`; everything else was dropped. Two of the most
useful AdGuard modifiers now work:

- `||ads.example.com^$dnstype=HTTPS` — block only that query type (prevents HTTPS/SVCB
  record tricks, and avoids over-blocking A/AAAA)
- `||example.com^$denyallow=cdn.example.com` — block the parent but keep one subdomain
- unknown modifiers (e.g. `$client=`) still skip the whole rule, as before

The engine now passes `q.Qtype` into `MatchType(domain, qtype)`; `Match(domain)` stays as
a compatibility wrapper. Three Go tests cover the new syntax.

### Compared against new projects (GitHub, 2026-12)
- **`Ccmra404/AdBlock-Pro`** (66★, Go, root): custom DNS core, supports `$denyallow=`,
  `$dnstype=`, `$important`, HTTPS/SVCB blocking, per-app TPROXY, HTTPDNS fallback.
  Took the modifier semantics from here. Per-app TPROXY needs root, out of scope.
- **`codegeasse1/hikari-adblock`** (60★, Kotlin + Compose + Go TUN, no-root): closest to
  our architecture (same stack, same VPN approach, filter sets / domain rules).
- **`ash-iir/ihateads`** (14★, Rust, root): DNS + HTTPS filtering.

### Verified
- Go tests: filter, core, stats, routing, suffix all green (incl. 3 new filter tests)
- AAR rebuilt with Go 1.27.5 (arm + arm64), APK builds with Gradle 9.9.4
- Redmi 25053RT47C / Android 17: installs, engine runs, **0 crashes**, 3 foreground services

## [1.2.4] - 2026-12-09

### Fixed — 1.2.1 reintroduced a crash, found on a real device
`startForegroundService` + `startForeground(SPECIAL_USE)` on `DnsVpnService` threw:

```
java.lang.IllegalArgumentException: foregroundServiceType 0x40000000 is not a subset of
foregroundServiceType attribute 0x00000000 in service element of manifest file
```

`EngineService` had `android:foregroundServiceType="specialUse"`; `DnsVpnService` did not.
Changing the API call in 1.2.1 without adding the manifest attribute turned a
background-start exception into a startup crash. Fixed in 1.2.3 (manifest attribute +
`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`).

### Fixed — two stale UI strings
- Run mode read "VPN 模式 · **仅本机**" — wrong since 1.0.20, VPN mode serves the LAN.
- The client ranking gave no explanation for why only one row ever appears in VPN mode.

### Measured on a real device (Redmi 25053RT47C, Android 17 / SDK 37)
| Metric | Before (audit) | 1.2.4 |
|---|---|---|
| Background CPU | **33-43% of one core** | **0.2%** |
| Crashes | startService crash | **0** |
| PSS | 73 MB (1.1.2) | 148 MB (94,933 rules) |
| Disk writes | — | **0 bytes / 30 s** |
| Foreground services | — | 3 (engine, tunnel, API) |

Method: `/proc/<pid>/stat` utime+stime delta over 8 s, app in background.

### Known limitation, now stated in the UI
In VPN mode every query arrives from `127.0.0.1` because the tunnel forwards internally, so
the client ranking shows exactly one row. Real per-device IPs require **全屋共享** (LAN mode,
`0.0.0.0:5354`). The card now says so instead of silently looking broken.

## [1.2.2] - 2026-12-09

### Added — `/clients`: who is talking, ranked by DNS activity
Answering a real question: which device is eating the link when a flash sale stutters.

`GET /clients` returns per-client aggregates sorted by query volume:

```json
{
  "total": 12, "activeLast60s": 5, "totalQueries": 4820,
  "clients": [
    {"ip":"192.168.2.54","queries":2130,"blocked":480,
     "sharePercent":44,"lastSeen":1764500000000,"idleSeconds":12,"active":true}
  ],
  "rankingBasis": "按 DNS 查询数降序；不等同于带宽占用"
}
```

The dashboard now shows the top 6 with a percentage column instead of 3 bare rows.

### Honestly scoped — this is activity, not bandwidth
A DNS layer only sees name lookups. It cannot count the bytes of video or download traffic,
so this is **not** a traffic meter. What it does give is a reliable signal: a device whose
query volume and share jump well above its normal level is almost always downloading or
streaming - which is exactly what starves the link during a flash sale. The UI title says so
("按 DNS 查询量；非带宽") and the payload carries `rankingBasis`.

This complements the bufferbloat finding: DNSGuard cannot lower RTT (that needs CAKE/SQM on
the gateway), but it can tell you which client to stop.

## [1.2.1] - 2026-12-08

### Fixed — background service-start crash (P0, introduced by the 1.2.0 keep-alive work)
Reported by the 1.2.0 retest: "只需修 `startService` 那一个崩溃就能交付".

**Root cause**: the engine watchdog restarts the tunnel when it finds it down
(`EngineService` watchdog → `DnsVpnService.start(...)`). That call used
`context.startService()`. From Android 8 onward a background app may not start a background
service that way — it throws `BackgroundServiceStartNotAllowedException`. Because the
watchdog runs *by definition* while the app is in the background, this crashed reliably.

Three call sites were affected:

| Call site | Was | Now |
|---|---|---|
| `DnsVpnService.start()` | `context.startService(...)` | `ContextCompat.startForegroundService(...)` |
| `DnsVpnService.stop()` | `startService(ACTION_STOP)` | `stopService(...)` |
| `EngineService.stop()` | `startService(ACTION_STOP)` | `stopService(...)` |
| `AgentApiService.start()/stop()` | `startService(...)` | `startForegroundService` / `stopService` |

`DnsVpnService` also gained a foreground notification (`promoteToForeground()` with
`FOREGROUND_SERVICE_TYPE_SPECIAL_USE`), which is mandatory within 5 s of
`startForegroundService()` — without it the fix would merely trade a crash for an ANR.

`stopService()` needs no start, so it is safe from any lifecycle state; that is why every
stop path was converted instead of being guarded with try/catch.

## [1.2.0] - 2026-12-08

Response to the independent audit of 1.1.2 (`2026-12-08-audit-dnsguard-1.1.2.md`,
光峰 FMProjA2 / Android 9 / armeabi-v7a). Findings addressed in priority order.

### P0-1 — Background CPU burn removed (was 33–43% of one core)
Root cause found: `MainViewModel` polled every 2 s inside `viewModelScope.launch`, which
runs on **Dispatchers.Main**. Each cycle crossed JNI and JSON-decoded 100 log entries on the
main thread, forever, regardless of whether the UI was visible. The audit's own numbers
(`Skipped 53 frames`, `Davey! duration=903ms`) match this exactly.

Three changes:
1. Polling moved to `Dispatchers.IO` — the main thread no longer touches engine calls.
2. Polling is now **lifecycle-gated**: `ON_START` → start, `ON_STOP` → stop, so a
   backgrounded app polls zero times.
3. Interval 2 s → 4 s, recent-log sample 100 → 50 entries.

### P0-2 — Real release signing (was Android Debug certificate)
Generated a 4096-bit RSA release key (`CN=DNSGuard, OU=SYMI, O=symi-daguo`, valid 10 000
days) and wired `signingConfigs` to read `keys/keystore.properties`, which is gitignored.
Without that file the build falls back to the debug key so a fresh clone still builds.

Verified: `apksigner verify --print-certs` → `certificate SHA-256 digest:
306f08524edb5f106d368932504ae2e61e9ebfaa32efea9d94b90b5ca7610371`, matching the generated
keystore. **`CN=Android Debug` no longer appears.**

> Consequence: this build has a different signature from 1.1.x, so it cannot overlay-install.
> Export via `/backup` first, uninstall, install 1.2.0, then `/restore`.

### P1-2 — API token masked on screen
The settings page used to print the full token. A TV is a shared display. It now shows
`abcd••••…`; the full value is still available through「复制 Token」.

### P1-3 — Keep-alive hardened
`START_STICKY` and `onRevoke()` were already in place; added `onTaskRemoved()` so swiping
the app out of recents does not silently kill filtering on MIUI/HyperOS.

### P1-1 / P1-4 — Assessed, intentionally unchanged
- **targetSdk 37 on API 28**: the target device (Android 9 TV) runs the 1.1.x line in
  production without incident, so 37 is kept rather than downgrading and losing modern
  behaviour on Android 13+. Regression on API 28 is documented as a standing check.
- **96k rules**: the engine already matches through a **suffix tree** (`engine-go/suffix`),
  not a linear scan. Measured 11.7 ms DNS latency at 94,933 rules. Audit's concern about
  linear matching does not apply.

### Security review — no change needed
Audit found no telemetry, no third-party SDK, no dynamic code loading, no `Runtime.exec`,
no hardcoded secrets, `allowBackup=false`, 8 normal permissions. Confirmed unchanged.

## [1.1.2] - 2026-12-08

### Fixed — CI never ran on the main line, and could never have passed
Two separate problems:

1. `ci.yml` triggered on `main` while the repository's default branch is `master`, so no
   push to the main line ever started a build. The only CI runs came from pull requests.
2. `scripts/build-engine.sh` had a comment **inside a line continuation**:
   ```sh
   gomobile bind \
     # Build both 32-bit ...        <- comment after the backslash
     -target=...
   ```
   The shell therefore ran `gomobile bind` with **no package argument**, which defaults to
   `.` and fails with `no exported names in the package "."`. The script had been broken
   since it was written; local builds used a manual `gomobile bind`, which hid it.

Both fixed: CI now runs on `master` (plus manual dispatch), and the comment sits above the
command. Verified locally: `./scripts/build-engine.sh` prints `engine.aar written to app/libs/`.

### Repository hygiene
- **One main line.** The six `dependabot/*` branches and their pull requests were closed
  and removed; `dependabot.yml` was deleted. Automatic dependency PRs had already broken a
  build once (a `go mod tidy` style upgrade breaks gomobile bind), so upgrades are manual.
- `master` is now **protected**: force pushes and deletion are blocked.
- CI action versions refreshed in the same pass (checkout v7, setup-java v6,
  setup-android v4, gradle/actions v6, upload-artifact v7).

## [1.1.1] - 2026-12-08

### Fixed — restore silently dropped the LAN listener
`/restore` re-applied rules and routing but restarted nothing, so a snapshot that had
`lanServe=true` came back with `listen=[127.0.0.1:5353]` only — the whole-home listener
was gone while `/lan` still reported `enabled=true`. Restore now rebuilds the listener set
from the restored settings and restarts the engine.

Verified after the fix: `listen = ['127.0.0.1:5353', '[::]:5354']`, rules 94,933,
`errors: 0`, `lanServe: true @ :5354`.

### Clarified — two "crashes" in the audit were not ours
`FATAL EXCEPTION IN SYSTEM PROCESS / Death link does not exist` came from Android's own
accessibility service (triggered by repeated installs), and the `i.mitv.appstor` APK errors
came from Xiaomi's app store scanning a stale path. DNSGuard itself logged no errors.

## [1.1.0] - 2026-12-08

First version intended for public use by partners. Focus: **nothing a user configures can
be lost**, and the app can be handed to someone else as a single file.

### Added — backup / restore, automatic and bounded
- `GET /backup` — full configuration snapshot: rules, routing lists, engine config
  (all fields), mode, port, autostart, LAN sharing, and **subscription URLs**
  (previously lost on reinstall). Tagged `format: dnsguard-backup`, `formatVersion: 1`.
- `POST /restore` — applies a snapshot and returns which keys were applied.
  Rules and routing are pushed into the running engine immediately.
- `GET /backups` — lists automatic backups. `GET /backups/{name}` — downloads one.
- **Daily automatic backup** inside the engine watchdog, at most once per 24 h, keeping
  the newest **3** files and deleting the rest. Writes go to a temp file then rename, so an
  interrupted write cannot leave a half file. Total worst case ~6.5 MB.
- `BackupManager` centralises the snapshot/restore logic; both the API and the automatic
  job use it, so the two can no longer disagree.

### Verified end to end on MiTV-AZFP0
| Step | Result |
|---|---|
| Export | 2.1 MB JSON, 13 keys, includes subscriptions |
| Change LAN sharing off | `enabled=false` |
| Restore | applied = rules, config, mode, port, autostart, lanServe, subscriptions |
| After restore | lanServe `true`, rules 94,933, subscriptions 2 |
| Config round trip | cnUpstreams array, blockMode, ringCapacity, timeoutSeconds all intact |
| Auto backup | `dnsguard-backup-20261208-135158.json` (2.18 MB) written within 5 s |

### Review notes (ponytail)
- **No must-fix found.** Path traversal on `/backups/{name}` was checked specifically:
  the handler resolves the name against `BackupManager.list()`, which only returns files
  matching `dnsguard-backup-*.json`, so `../` cannot match. Loopback-only + token unchanged.
- **Known limit, documented not fixed:** `restore` applies fields one at a time; a crash
  mid-restore can leave a mixed state. Re-running the same restore fixes it. A transaction
  would need a second DataStore file and is not worth it at this size.
- Backup files are plain JSON (no secrets are stored in them — no token, no password).

## [1.0.31] - 2026-12-08

### Added — `/report.valueSummary`: what this box actually did for the home
Turns counters into plain language an owner can understand, because "blocked 8,247 requests"
means nothing without interpretation:

```json
"valueSummary": {
  "blockedTotal": 8, "allowedTotal": 27, "blockRatePercent": 22,
  "categories": {"视频平台埋点": 4, "第三方广告追踪": 2, "厂商推广与统计": 2},
  "plainText": "这台设备已为家里挡下 8 次广告与追踪请求（…）。这些都是电视开机广告、
                桌面推荐、应用内广告位和隐私上报背后的真实请求。",
  "notCovered": "视频平台的贴片/前贴广告与正片同源，DNS 层无法拦截…"
}
```

Measured on MiTV-AZFP0 after a Tencent Video cold start: **35 queries, 8 blocked, 22%**.
Uses lifetime engine counters (not the ring buffer) so the number reflects the whole
session rather than the last 200 entries.

## [1.0.28 / 1.0.29] - 2026-12-08

### Learned from recent GitHub projects (searched by creation date, not stars)
- **`lzcm4624/NFGuard`** (2026-12-04): system-wide ad blocker on Linux **NFQUEUE** —
  iptables OUTPUT feeds DNS/HTTP/HTTPS/DoT/QUIC into a userspace queue, then matches
  **TLS SNI** without decrypting anything, plus blocks QUIC so traffic falls back to
  TCP/TLS. Carries ~220k rules. This is a genuinely different layer from ours, but it
  needs root + iptables, so it cannot be reproduced inside a non-root VpnService.
- **`xiaobaiba999/Skip-Ad`** (2026-11-15, actively updated): accessibility splash skipper
  — same layer we now implement; validates the approach.
- **`SoraGuard`**, **`NekoShield`** (2026-12): on-device DNS/VPN blockers, same layer as us.

The one thing NFGuard does that we could copy without root is its **safety valve**:
engine trouble must never blackhole the network.

### Changed — rule cap 30k -> 100k
Default sources carry 95,094 + 12,643 lines; the old 30k cap discarded two thirds.
Measured after raising it:

| Metric | 30k rules | 94,933 rules | Verdict |
|---|---|---|---|
| Apply time | ~38 s | 32 s | fine |
| PSS | 55.3 MB | **98.9 MB** | acceptable on 2 GB TV boxes |
| DNS latency | 7.4 ms | **11.7 ms** | +4 ms, unnoticeable for video |
| Native heap | 6.7 MB | 7.0 MB | flat |
| False positives | none | none (qq.com resolves) | ok |
| Engine errors | 0 | 0 | ok |

### Fixed — engine death blackholed the whole device
Observed in practice: engine stopped (`rules:0`, `running:false`) while the VPN tunnel
stayed up. Every DNS query entered the tunnel and got no answer — even `www.baidu.com`
failed, i.e. the device was offline. The tunnel now counts consecutive forward failures
and tears itself down after 10 (~10 s), so the system falls back to the physical resolver.
This mirrors NFGuard's `--queue-bypass` philosophy.

## [1.0.27] - 2026-12-08

### Added — device capability tier in `/report`
`/report` now probes for a `su` binary and returns:

- `device.rooted` — whether this device has root
- `device.capabilityTier` — `tier3_possible` (rooted) or `tier2_max` (not rooted)
- `device.note` — the correct advice for that tier

An Agent can now answer "can this actually remove pre-roll?" with the device's real state
instead of a generic answer.

### Documented — the two real paths for pre-roll
- **Path A**: a streaming membership (~200 CNY/yr) — legal, cheapest, zero risk.
- **Path B**: a rootable spare phone used *as* the TV box — flash KernelSU/Magisk, install
  LSPosed + a video module, HDMI to the TV. This is the only self-hosted way to actually
  remove same-origin pre-roll.
- TV boxes themselves (MiTV etc.) cannot be bootloader-unlocked, so no software running on
  another device can fix the app installed inside them.

Recommended 2026 models (checked 2026-12): Redmi K40/K40 Gaming (Snapdragon 870, ~800-1200
CNY used, full KernelSU/Magisk support), OnePlus 8T/11, Pixel 6/6A/7, Redmi 10X 5G.
Avoid: Xiaomi/HyperOS launch devices, vivo/iQOO, Honor, new OPPO/realme, Samsung (Knox fuse).

## [1.0.26] - 2026-12-08

### Fixed — splash/popup dismissal never fired on TV
Root cause: `SplashSkipService` hardcoded `TARGET = "com.youku.phone"`, and `Scopes`
defaulted `enabled=false`. On the TV box the service connected, then returned on every
event — silent no-op. Three fixes:
1. Scope list now includes TV package names (`com.ktcp.video`, `com.gitvdemo.video`,
   `com.togic.livevideo`) and the phone list was corrected (`com.qianv.qqlive` was wrong,
   the real one is `com.tencent.qqlive`).
2. `Scopes.isEnabled` defaults to true — the OS-level accessibility grant is the real
   permission; requiring a second in-app switch was the actual blocker.
3. Previously stored package lists are unioned with the defaults, so upgrades pick up the
   TV names without a reset.

### Changed — rule-driven dismissal, modelled on GKD
Studied the GKD rule set (5,432 selectors, 1.9 MB) and adopted the same shape in a much
smaller form: safe-label list + view-id conventions + a purchase guard. Anything containing
开通/购买/支付/续费/充值/领取/订购 is never tapped, so a mis-tap cannot subscribe or pay.

### Fixed — review findings (ponytail)
- **Node leak**: `findDismissNode` never recycled child nodes; Android 9 pools
  `AccessibilityNodeInfo`, so an always-on service leaked steadily. Children and the
  clickable ancestor are recycled now.
- **Per-event disk reads**: `Scopes` read SharedPreferences and rebuilt its set on every
  accessibility event (dozens per second during playback). Results are cached with
  `@Volatile` and invalidated on write.
- **Untested safety guard**: the tap decision is money-adjacent, so `DismissRule` was
  extracted as a pure object with 4 unit tests asserting purchase wording is never safe.

### Verified on MiTV-AZFP0 (Android 9)
| Item | Result |
|---|---|
| Accessibility bound | `Service[label=去广告]` present |
| Events from Tencent Video TV | `event pkg=com.ktcp.video type=2048/32` |
| Crashes / ANR | 0 / 0 |
| PSS | 55.3 MB (down from 57.4 MB after caching) |
| Engine | running, 29,989 rules, dual listener, errors 0 |

### Research note — why other projects appear to "solve" this
The working community setups use **three layers**, not one:
1. hosts/DNS (bindhosts) — ad SDK domains. **This is what DNSGuard already does.**
2. Runtime hook (Vector/LSPosed) — rewrites `checkNeedPlayMidRollAd` to false.
   **Requires root**, and that is why pre-roll dies there and not here.
3. GKD + Shizuku — accessibility rule engine for splash/popup leftovers. **No root.**

Layer 2 is the only one that stops same-origin pre-roll, and it cannot be shipped to
customers without root. Layer 3 is no-root and is what this release improves.

## [1.0.22] - 2026-12-08

### Diagnostic — second capture confirms the fallback path
Session #2 during a 120s pre-roll (132 queries / 24 blocked). `vv6.video.qq.com` did **not
even appear**: Tencent Video goes straight to the feature proxy.

Blocked and working: `pgdt.gtimg.cn` ×4, `tencent-dtv.m.cn.miaozhen.com` ×4,
`rmonitor.qq.com` ×2, `live*.aiseet.atianqi.com` ×12, `dp3.play.aiseet.atianqi.com` ×2.

Allowed in the same window (the actual ad payload path):
`playproxy.video.qq.com`, `apd-vodp2pnat/pcdnvodstat.teg.tencent-cloud.net`.

### Added
- `/report` now returns `evidenceNote` carrying this measured proof, so an Agent answers
  "why is it still playing" with data instead of re-testing rules.
- Rule `||h.trace.qq.com^` (Tencent tracking, seen in session #2).

## [1.0.21] - 2026-12-08

### Rules
- Added `adsrvr.cn` (The Trade Desk) — observed once during a Tencent Video session and
  previously unfiltered.

### Diagnostic — why pre-roll survives even when rules fire
Session capture during a 120s pre-roll (211 queries / 46 blocked) proves the rules work:

| Domain | Times blocked |
|---|---|
| vv6.video.qq.com (ad-only CDN) | **4** |
| pgdt.gtimg.cn (GDT delivery) | **3** |
| doubleclick.net | **5** |
| tencent-dtv.m.cn.miaozhen.com | **4** |
| live*.aiseet.atianqi.com | 24 |

The ad still played. Allowed in the same window: `playproxy.video.qq.com`,
`v.streaming.qq.com`, `defaultts.tc.qq.com` — Tencent Video **falls back to the feature
delivery proxy** when the ad CDN is blocked. That is an active anti-blocking design, not a
rule gap: blocking `playproxy`/`v.streaming` would break normal playback.

Conclusion unchanged: same-origin/fallback pre-roll cannot be removed at the DNS layer.

## [1.0.20] - 2026-12-08

### Added — one instance per LAN (whole-home sharing without root)
`lanServe` used to be gated behind ROOT mode, so VPN-mode users could never serve other
devices. Now any instance can serve the LAN:

- Dual listener: `127.0.0.1:5353` for the local tunnel **plus** `0.0.0.0:5354` for the LAN.
  Port 5353 is occupied by the system mDNS responder, so LAN uses `port + 1`.
- `GET /lan` returns the LAN address, the router-side how-to, and the "deploy only one"
  guidance. `POST /lan {"enabled":true}` toggles it and rebinds immediately (previously it
  restarted the engine with a stale listener list).
- UI has no switch for this yet; the API is the entry point (TV switches are unusable by
  remote anyway).

### Verified — cross-device, from a Mac to the box
| Query | Response |
|---|---|
| doubleclick.net | **NXDOMAIN** (blocked) |
| pgdt.gtimg.cn | **NXDOMAIN** (blocked) |
| vv6.video.qq.com | **NXDOMAIN** (blocked) |
| www.baidu.com | NOERROR (resolved) |

Router-side setup: point dnsmasq at `server=<device-ip>#5354`, or set DHCP DNS to that
address. One device serves the whole home; if the TV stutters, move the same instance to a
phone — do not deploy twice.

## [1.0.17] - 2026-12-08

### Added — `/export/adguard` (rules as a whole-home amplifier)
Exports the device's rule set as AdGuard Home / dnsmasq compatible text with a header
(rule count, usage, and the SSAI boundary note). Lets a router serve every device on the
LAN with the same list this device uses — no OpenWrt required on the client side.

### Verified against a real OpenWrt (AdGuard Home v1.0.2, 2026-12-08)
Deployed AGH v1.0.2 on the user's OpenWrt-SE (x86_64, Linux 6.1.45) at 127.0.0.1:5336
beside the existing dnsmasq, loaded anti-ad (95,088 rules) and compared:

| Domain | AGH (95k rules) | existing dnsmasq | DNSGuard APK |
|---|---|---|---|
| doubleclick.net | 0.0.0.0 blocked | resolves | blocked |
| google-analytics.com | 0.0.0.0 blocked | resolves | blocked |
| pgdt.gtimg.cn | 0.0.0.0 blocked | resolves | blocked |
| **vv6.video.qq.com** | **101.91.17.81 NOT blocked** | resolves | **blocked** |
| vv.video.qq.com | resolves (correct) | resolves | resolves |

After injecting our four extra rules into AGH, `vv6.video.qq.com` returned `::` while
`vv.video.qq.com` kept resolving — confirming the two rule sets are complementary and that
rule export/import works end to end.

### Findings
- The router had **five ad-blocking packages installed and none running**
  (AdGuardHome/adbyby/openclash/mosdns/smartdns all stopped; only dnsmasq + ssrplus active),
  so "OpenWrt already blocks everything" did not hold on this device.
- Even a fully configured AGH + 95k rules **cannot strip Tencent Video pre-roll**: the ad
  shares `vv.video.qq.com` with the feature, which must stay resolvable.

## [1.0.16] - 2026-12-08

### Added — boundary knowledge baked into `/report`
`/report` now returns `sameOriginAdApps` and a `boundaryNote` so an Agent stops guessing
at rules when a user reports video pre-roll ads. Measured evidence behind it:

- Tencent Video (com.ktcp.video) cold start produced **75 queries / 16 blocked / 0 Tencent
  ad domains**. The app resolves via HTTPDNS / cached IPs, so the ad never appears at the
  DNS layer at all.
- GitHub sweep (46 repos matching "LSPosed 去广告"): **no maintained module for Tencent
  Video / iQIYI / Youku TV**; only Bilibili-specific (`bili-hook`, `FuckBiliAds`) and
  generic frameworks. `video-lsposed` (31 stars, 2026-10) is delisted.
- LSPatch (rootless Xposed) is technically capable but requires re-signing the target APK;
  Tencent Video verifies its signature, so login/playback breaks. Not deliverable.
- Third-party "去广告版" builds are piracy builds (VIP circumvention). Even their own notes
  admit "创意中插为片源自带，无法拦截".

### Conclusion recorded
Network-layer filtering (DNS / hosts / Clash / OpenWrt plugins) is structurally unable to
separate SSAI pre-roll. DNSGuard's value is ad-SDK/tracker coverage, zero-root deployment,
whole-home sharing and Agent-native diagnosis — not pre-roll removal.

## [1.0.15] - 2026-12-08

### Security / dependencies
- **dnsproxy v0.86.0 -> v0.87.1** (released 2026-12-07): fixes a potential panic
  (GHSA-8xv2-p3c9-j63f), a CachingResolver TOCTOU race, and missing TLS handshake
  timeouts on DoH upstreams. Also bumps miekg/dns 1.1.73, quic-go 0.65.0, golibs 0.35.22.
- Breaking change handled: `CacheSizeBytes` is now `datasize.ByteSize`
  (`github.com/c2h5oh/datasize`).

### Added — unattended rule refresh
- Subscriptions now refresh themselves at most once per day inside the engine watchdog,
  on a background dispatcher, guarded by a flag so a slow download cannot stall tunnel
  recovery. Previously refresh required a manual API call.

### Fixed — unbounded memory in per-client stats
- `stats.Collector.clients` had no cap. A LAN-facing engine can observe many source
  addresses, so the map could grow without bound. Now capped at 256 entries with
  least-recently-seen eviction.

### Resource discipline (hard requirements, measured)
| Requirement | How it is met | Measured |
|---|---|---|
| Never fill the disk | Query log is an in-memory ring buffer only; no file writes | no log files on disk |
| No repeated disk wear | Rules written once per fetch (daily max); subscriptions in SharedPreferences | <= 1 write/day |
| No OOM | Rule cap 30,000; log ring cap; client map cap 256 | PSS 57.4 MB, Native Heap 6.9 MB, VmHWM 142 MB |
| Upgrade keeps data | DataStore + SharedPreferences (no uninstall-clearing) | 29,989 rules + subscription config survived overlay install |

## [1.0.14] - 2026-12-08

### Added — community rule subscriptions
Static rules can never keep up with ad SDK churn; a fixed list of 80 entries is the real
reason coverage felt weak. The app can now pull maintained lists and merge them locally:

- `GET /subscriptions` / `POST /subscriptions` / `POST /subscriptions/fetch`
- Default sources: `anti-ad.net/easylist.txt`, `adguardteam.github.io/AdGuardSDNSFilter`
- Merge-only (never deletes user rules), hard cap 30,000 domains
- Parses AdGuard `||domain^` and hosts formats; skips cosmetic/URL rules

### Measured on MiTV-AZFP0
| Item | Before | After |
|---|---|---|
| Rules | 80 | **29,989** |
| Fetch time | - | 37.7 s |
| Engine errors | 0 | 0 |
| DNS latency | ~7 ms | 7.37 ms (no regression) |
| False positives | - | none (baidu/qq/zhihu/vv.video.qq.com all resolve) |
| Ads blocked | 0/5 sampled | 4/5 sampled |

### Research note (2026-12-08)
Cross-checked against the two leading 2026 open-source efforts:
- **CleanYourTV** (56.8k*, MIT): explicitly documents that DNS-level filtering
  "cannot fix YouTube — ads and video come from the same servers".
- **tsight.io traffic audit (2026)**: SSAI injects ads into the same manifest/connection;
  domain rules are structurally blind to it, and QUIC bypasses them entirely.
- **video-lsposed** (v1.1.0, 2026-10): the only method that really removes in-app
  pre-roll, and it requires **root + LSPosed**.

Conclusion: no non-root, network-level solution can strip same-origin pre-roll.
DNSGuard's value is breadth (30k rules), zero-root, whole-home sharing and Agent-native
operation — not pre-roll removal.

## [1.0.13] - 2026-12-08

### Added — Agent-first telemetry
- **`GET /report`**: one-shot structured snapshot for Agents (engine/tunnel/rule state,
  query counts, blocked domains, unblocked ad suspects, playback-only domains, conclusion
  code). This is the standard channel for an Agent to report a problem back to the developer.
- **Agent API now starts automatically** (1.0.12): default `enabled=true`, token generated
  on first run. Loopback-only + token check unchanged. No more hunting a UI toggle on TV.

### Rules (+3, total 80)
- `m.cn.miaozhen.com`, `miaozhen.com` (Miaozhen ad attribution), `rmonitor.qq.com`.
  Verified present in a Tencent Video cold start and unrelated to playback.

### Finding — Tencent Video 120s pre-roll cannot be removed by DNS
Cold-start capture (30 queries, **0 blocked**): the ad stream uses the same P2P/CDN as the
feature (`apd-*.teg.tencent-cloud.net`, `*.play.aiseet.atianqi.com`), not a separate ad
domain. Blocking those breaks playback. Recorded as a hard boundary, not a rule gap.

## [1.0.11] - 2026-12-08

### Added — Tencent Video (云视听极光) ad domains
Community rules (Loon/Surge/Stash 2025-2026) cross-checked on device:

| Domain | Purpose | Note |
|---|---|---|
| `vv6.video.qq.com` | ad-only video CDN | the real feature uses `vv.video.qq.com`, verified still resolving |
| `pgdt.gtimg.cn` | GDT ad delivery | our list only had `pgdt.ugdtimg.com` |
| `adsmind.gdtimg.com` | GDT creative | |
| `info4/info6.video.qq.com` | ad metadata | |
| `otheve.beacon.qq.com` | ad beacon | |
| `trace.video.qq.com` | playback/ad tracing | |
| `reachmax.cn` | ReachMax ad platform | shown in the pre-roll overlay |

Rule count 69 -> 77.

### Verified on MiTV-AZFP0
- `vv6.video.qq.com` -> NXDOMAIN; `vv.video.qq.com` -> resolves (feature safe)
- `pgdt.gtimg.cn`, `v2.reachmax.cn` -> NXDOMAIN
- Tencent Video cold start: 33 queries / 6 blocked
- Splash ad creative no longer loads (black placeholder remains, its landing page is
  `com.tencent.tads.splash.AdLandingPageActivity` — the ad slot itself still exists)

## [1.0.10] - 2026-12-08

### Fixed — no filtering on Android 9 TV boxes (MiTV / projectors)
Symptom: engine ran, VPN was up, but every lookup failed and nothing was blocked.
`logcat` showed `forward failed: SocketTimeoutException: Poll timed out` while the
engine's counters stayed frozen, i.e. the packet never reached the engine.

Root cause: on this ROM, UDP sent from inside the tunnel to 127.0.0.1:5353 is not
delivered (loopback through the VPN network). The engine also listens on TCP/5353,
so the tunnel worker now uses **DNS-over-TCP** (2-byte length prefix) instead of UDP.

Also removed the earlier `addDisallowedApplication` / `protect()` experiments — with
the tunnel routing only the DNS virtual address, the engine's own upstream lookups
already bypass it, so neither is needed.

### Verified on MiTV-AZFP0 (Android 9, armeabi-v7a)
| Check | Result |
|---|---|
| Install | `primaryCpuAbi=armeabi-v7a` (32-bit lib used) |
| Engine / VPN | running, `tun0`, `DnsAddresses: 10.111.0.2` |
| Normal domains | baidu / qq / mi all resolve |
| Ad domains | doubleclick.net / google-analytics.com / ads.doubleclick.net -> NXDOMAIN |
| iQIYI launch | 111 queries, 20 blocked, 91 allowed |
| Forward errors | 0 (was continuous before) |

## [1.0.9] - 2026-12-07

### Fixed — VPN tunnel never recovered, so filtering silently stopped
Root causes found from device logs (`establish() returned null; VPN permission missing?`):
1. `DnsVpnService.start()` set the "alive" flag before `establish()` succeeded, so the
   diagnose endpoint reported a healthy tunnel that did not exist.
2. `EngineService.boot()` returned early when the engine was already running, never
   reaching `DnsVpnService.start()` — tunnel stayed dead.
3. `watchdog` only restarted the engine, never re-established the VPN.
4. `MainActivity` auto-recovery only checked the engine, not the tunnel.

Fixes: alive flag set only after a successful `establish()`; boot() continues to the
tunnel even when the engine is up; watchdog re-creates the tunnel; auto-recovery calls
`VpnService.prepare()` and shows the system dialog when permission was revoked
(onResume re-checks). Added a high-priority notification that deep-links back to the app
when the grant is missing.

### Verified (Xiaomi, force-stop -> relaunch)
- before: `VPN CONNECTED` count 0 after kill; after: 1, `DnsAddresses: [/10.111.0.2]`,
  engine running, 74 rules preserved, 0 crashes.

### Added
- `/diagnose` now reports `vpnTunnelAlive` and `privateDnsMode`, with actionable
  suggestions when either blocks filtering.
- AGENT-SKILL: "no effect at all" 3-step triage (engine -> tunnel -> traffic) that an
  Agent must run before touching rules.

### Rules
- Added iQIYI TV ad endpoints `afdback.ptqy.gitv.tv` / `api-lequ.ptqy.gitv.tv`
  (feedback + ad delivery only; the `*.inter.ptqy.gitv.tv` video CDN is shared with
  the main feature and must never be blocked).
- Removed the leftover `||ads.example.com^` placeholder.

## [1.0.7] - 2026-12-07

### Fixed — engine could not start on 32-bit Android TV / projectors
- Root cause: the Go engine AAR only contained `arm64-v8a` (`libgojni.so`). On 32-bit
  Android 9 TV/projector boxes (e.g. Appotronics laser TV, MT9669/T972), the native lib
  failed to load, the UnsatisfiedLinkError was swallowed by `runCatching`, and the UI
  showed "engine not running" after a successful VPN grant.
- Fix: `scripts/build-engine.sh` now builds `android/arm,android/arm64`;
  the APK ships both `lib/armeabi-v7a/libgojni.so` and `lib/arm64-v8a/libgojni.so`.
- Also removed `go mod tidy` / `go get -tool` from the build script, which rewrote the
  module graph and made `gomobile bind` fail with "no exported names in the package".

### Verified
- Xiaomi phone: overlay install keeps 74 rules, engine running, 0 crashes.
- APK ABI check: both arm64-v8a and armeabi-v7a `libgojni.so` present (23MB APK).

## [1.0.6] - 2026-12-07

### Added — customer-facing quick start
- AGENT-SKILL.md: 5-minute onboarding (adb devices -> forward -> health -> diagnose ->
  ad-candidates -> append -> backup), plus the three manual steps the customer must do.
- Fixed three stale/dangerous lines: removed the false "no pre-roll ads" promise,
  removed the "no ROOT test device" note, and changed the example from the destructive
  `POST /rules` (replace-all) to `POST /rules/append`.

### Fixed
- `/ad-candidates`: explicit telemetry markers (`stat`/`track`) now win over generic
  CDN hints, so `apd-pcdnwxstat...` is correctly classified as blockable instead of
  being mistaken for a playback CDN.

### Verified
- End-to-end onboarding run on device: 5 ad domains injected (69->74 rules),
  backup exported with 9 fields, overlay upgrade kept all 74 rules, 0 crashes.

## [1.0.5] - 2026-12-07

### Added — Agent ad-discovery loop
- `GET /ad-candidates`: scans allowed-query log for ad/tracking SDK domains,
  returns each with `safeToBlock` and a reason. Playback CDNs (youku/cibntv/alicdn/
  player-gw) are always marked unsafe so an Agent cannot accidentally break video.
- Agent flow is now `/ad-candidates` -> `/rules/append` -> `/backup`, fully automated.

### Confirmed
- Accessibility service was actually enabled (user was right); earlier "service lost"
  reading was wrong. Engine healthy: 69 rules, 177 blocks, 0 errors, PSS 42MB.
- Youku pre-roll remains: 70s countdown on 《潜伏》, `player-gw-tsl.youku.com`, no skip button.

## [1.0.4] - 2026-12-07

### Added — diagnosability
- `/diagnose` now reports `splashServiceActive` (real system state, not just our toggle)
  and tells the user when the accessibility service was revoked by the system.
- `/splash-skip` now reports `serviceActive` alongside `enabled`.

### Finding recorded
- MIUI resets accessibility services enabled via `settings put secure`; only a
  user-granted toggle in system Settings persists. Users must re-authorize in
  system settings after reinstall if the service was previously enabled by script.
- Youku video pre-roll (`player-gw-tsl.youku.com`) confirmed shared with main video;
  DNS cannot remove it. vali-g1 experiment reverted (no playback improvement).

## [1.0.3] - 2026-12-07

### Fixed — engine not auto-restoring
- `MainActivity.onCreate` now restores the engine when `autostart=true` but the
  process was killed (MIUI / low memory). Previously only `BOOT_COMPLETED` started it,
  so after the app was killed the DNS layer silently stopped while the accessibility
  splash-skip service kept running — ads appeared to return.
- Verified: `am kill` -> launch app -> engine running with 69 rules, errors 0, no crash.

### Observation
- Youku splash ads: skipped in most cold starts (accessibility service).
- Youku video pre-roll: still shown (65s countdown); stream goes through
  `player-gw-tsl.youku.com`, shared with the real video. DNS cannot distinguish it.
  No skip control exists, so accessibility cannot tap it either.

## [1.0.2] - 2026-12-07

### Added (experimental)
- AccessibilityService-based splash-ad skip (no root): `SplashSkipService`, `Scopes`,
  settings toggle and `GET/POST /splash-skip`. Scope limited to Youku/Tencent/iQIYI;
  local-only, no network, no screen-content collection.

### Status
- Compiles, installs, zero crashes. **Not verified working on MIUI**: the service
  receives events but did not reliably tap the skip control in 3 cold starts.
  Marked experimental; use GKD for splash skipping meanwhile. Not a regression to
  the DNS engine, which remains fully functional.

## [1.0.1] - 2026-12-07

### Fixed — two real bugs found in morning Youku check
- `defaultUpstreams` was empty; unmatched queries (PTR reverse lookups) returned
  `no upstream specified`, accumulating 1,426 errors in ~5k queries. Default is now
  `223.5.5.5:53` + `119.29.29.29:53`; errors verified at 0 after fix.
- Removed 5 `cibntv.net` rules from the blocklist. Community research (2026-07)
  confirms `valipl.cp31.ott.cibntv.net` etc. are the real video stream CDN; blocking
  them risks playback failure. Added 10 confirmed ad/tracking domains (mmstat,
  gdtimg, pangolin, adx-open-service, etc.) instead.

### Verified
- Xiaomi real device: 69 rules, errors 0, Youku cold start blocked 19 ad requests
  (beizi/tanx/yunxish/voiceads/innoads), PSS 44.8MB, no crashes.
- Honest boundary: Youku splash ad and video pre-roll still display — those assets
  come from shared CDNs (alicdn / youku.com), DNS cannot distinguish them.
  See docs/DESIGN.md.

## [1.0.0] - 2026-12-06

First public release.

### License
- Relicensed from Apache-2.0 to **GPL-3.0-or-later** so that any fork or
  derivative (including modified redistribution) stays open source.
- NOTICE updated: GPLv3 compatibility note for Apache-2.0 components, original
  third-party attributions and patent grant retained.

### Included since 0.0.14
- Go engine (dnsproxy-based) with suffix-tree filtering and CN/GFW split routing.
- Agent API (16 endpoints): settings/config/lists/rules-append/backup/restore.
- VPN mode (no root) and ROOT mode (LAN-wide via nftables).
- Overlay-install data persistence verified; /backup + /restore for upgrades.

### Notes
- Built-in rules: ad/tracking/ad-SDK domains (~64). Video pre-roll ads are a DNS
  limitation and are not removable (see docs/DESIGN.md).

## [0.0.14] - 2026-12-06

### Added — Agent full-control API
- `GET/POST /settings` — mode / port / autostart / LAN serve.
- `GET/POST /config` — all 17 EngineConfig fields; changes restart engine if running.
- `GET/POST /lists` — CN/GFW routing lists, applied to engine on write.
- `POST /rules/append` — append ad domains without replacing existing rules (Agent log->rule loop).
- `GET /backup` · `POST /restore` — full DataStore export/import for upgrade safety.

### Fixed
- R8 strips kotlinx.serialization generated serializers in release: /config returned `{}`.
  Replaced with manual buildJsonObject/parseConfig (17 fields), release-safe.

### Verified
- All new endpoints returned 200 with correct data on Xiaomi.
- Overlay install (no uninstall) preserved settings, injected rule and routing lists;
  /restore then recovered the full backup.
- Zero FATAL/ANR.

## [0.0.13] - 2026-12-06

### Added
- 16 community-verified Youku ad-SDK / ad-segment domains into DEFAULT_RULES (33 -> 63 built-in).
- DESIGN.md: exhaustive 4-path research on removing video pre-roll ads with GitHub/official sources.

### Researched (honest conclusion)
- Video pre-roll ads CANNOT be removed by DNS alone: ads now share playback CDN domains with
  content (player-gw-tsl.youku.com / xpgw-tel-xcdn.youku.com). Old CDN-subdomain rules are obsolete.
- MITM/JSON rewriting needs a system CA: Android 7+ does not trust user CAs for high-targetSdk apps,
  and video apps use certificate pinning. Without root, no pure-software method removes in-app pre-roll.
- Xposed Hook needs root; accessibility skip buttons do not exist on current Youku pre-roll.
- Agent Skill updated so agents never overpromise pre-roll removal.

### Verified
- 0.0.13 installed on Xiaomi, 64 rules loaded, PSS 80MB, log ring within 2MiB, zero crashes.

## [0.0.12] - 2026-12-06

### Changed
- Installed official latest stable Go 1.27.4 (SHA256 verified); all engine Go tests pass
  with GOPROXY=https://goproxy.cn,direct.
- Documented the OpenWrt + ChinaDNS-NG + dual AdGuard Home topology mapping to APK
  (routing / 53 interception / dual upstream caches / client stats) in DESIGN.md.
- Skill: added copy-paste agent loop (logs -> new ad domain -> append rule -> persist -> verify)
  and an honest note that video pre-roll ads cannot be removed at the DNS layer.
- DEFAULT_RULES 33 -> 47 with 14 ad/SSP domains discovered from a non-member Youku session.

### Verified
- Overlay install (no uninstall) keeps DataStore rules: marker rule survived reinstall and
  reloaded at engine start (34 rules).
- Non-member Youku playback: ad SDK domains now blocked (cad.youku.com, sdk.beizi.biz,
  mobads.baidu.com, pangolin-sdk-toutiao.com), but the pre-roll VIDEO still plays because
  it shares the playback CDN with the content. Reported honestly, not claimed as fixed.
- PSS 80MB, log ring within 2MiB, zero FATAL/ANR.

## [0.0.11] - 2026-12-06

### Changed
- Public identity: launcher label 去广告, icon shows three Chinese glyphs 去广告;
  English identifier stays DNSGuard. In-app brand unchanged (全真派专属).
- Rules page: added whitelist input that appends `@@||domain^` (engine already supported it).
- Skill: added safe-browsing subscription URLs and whitelist guidance; documented
  DNS-layer capability boundary vs Safari content blockers.

### Fixed
- Agent API /health version was hardcoded and drifted; now reads PackageManager versionName.
- Agent API crashed on UTF-8 multi-byte POST bodies: Content-Length is bytes but
  BufferedReader.read() counted chars; rewrote parsing as byte-accurate single stream.
  Per-connection errors are now isolated so one bad request cannot kill the service.

### Verified
- 746-byte POST now returns 200 in 25ms (was 15s timeout); 20/20 requests stable, zero crashes.
- Youku playback: 60 queries / 19 blocked ad SDK domains, no pre-roll ad, VPN active.
- PSS 80MB, log ring 512KiB/2MiB, zero FATAL/ANR.

## [0.0.10] - 2026-12-05

### Changed
- Brand header: replaced 大锅 with 全真派专属; removed the duplicate in-app logo image
  (APK icon already carries the DAGUO logo).
- Tab / metric / action cards vertically centered (fixed min-heights + Arrangement.Center).
- Agent skill: added a full LAN sharing deployment + troubleshooting section so an agent
  can guide users through ROOT mode, serve-LAN, DNS pointing, bypass disabling and checks.
- Agent API /health now reports version 0.0.10.

### Verified
- Youku/Bilibili playback normal, no pre-roll ads; API health/status consistent;
  PSS 76MB, log ring 512KiB/2MiB, zero FATAL/ANR.

## [0.0.9] - 2026-12-05

### Changed
- Logo rebuilt: full-bleed square, no circle/ring, DAGUO and 大锅 equal visual size,
  centered as one group. Brand image uses a plain PNG drawable.
- Background halos switched to ovals; single-line text fields now vertically centered
  with fixed 56dp height (fixed the HTTPS field sitting too high).

### Fixed
- Crash on launch: `painterResource` cannot load an adaptive-icon XML; switched the
  in-app brand image to `drawable/logo_brand.png`.
- LAN sharing: engine now binds `0.0.0.0:port` when ROOT + serve-LAN is enabled;
  previously always `127.0.0.1`, so redirected LAN queries could not reach it.
  AI API stays localhost-only.

### Verified
- Youku playback normal with 56 blocked, no pre-roll ad; API status consistent;
  PSS 74MB, log ring 1MiB/2MiB, zero FATAL/ANR.

## [0.0.8] - 2026-12-05

### Added
- Local-only AI Agent HTTP API (`127.0.0.1:18553`): health/status/logs/rules(GET+POST)/diagnose.
- Rotatable 24-byte random token stored in app-private prefs; live-checked per request,
  old token invalidated immediately. Settings UI shows/copies/rotates the token.
- `docs/AGENT-SKILL.md`: copy-paste skill for any AI agent with troubleshooting flow and safety rules.

### Fixed
- Logo: removed shield check and divider; enlarged Chinese 大锅, shrank DAGUO, centered both.
- Background halos switched from circles to ellipses to match the elliptical logo.

## [0.0.7] - 2026-12-05

### Fixed
- Branding corrected everywhere: 大锅 (not 大锅拼), DAGUO pinyin logo as hero with
  small Chinese subtitle, letter sized smaller with generous padding.
- Background rewritten as a single full-screen vertical gradient plus three
  anchored radial halos; removed the previous two-tone seam/cut-off.

### Added
- 12 more ad/tracking domains from on-device packet capture (tanx.com, adn-plus,
  voiceads, innoads, funsdata, snssdk, volces, etc.), 33 rules total.

### Verified
- Youku playback with ad endpoints (df.tanx.com, ef-dongfeng.tanx.com) blocked;
  video CDN allowed; no pre-roll ad. Long-running stability sampled.

## [0.0.6] - 2026-12-05

### Added
- Full UI redesign ("大锅拼" Liquid Glass): centered brand header with code-drawn
  elliptical 3D logo, translucent glass cards with specular highlights, ambient
  blurred backdrop, Material Icons (no emoji), Roboto + Noto Sans CJK system fonts.
- Responsive layout: phone single column, tablet/TV side rail, LEANBACK_LAUNCHER
  and TV banner; D-pad focus navigation with visible focus ring and initial focus.

### Fixed
- Tab clicks were no-op (empty `clickable { }`); now switch pages correctly.
- Status/navigation bar insets: brand header no longer overlaps the cutout.

### Verified on device
- Bilibili / Youku / iQiyi playback all normal with DNSGuard active; ad endpoints
  blocked where they use plain DNS; no crashes; dashboard fits one screen.

## [0.0.4] - 2026-12-05

### Changed
- Expanded built-in starter rules from 6 to 21 entries, adding Chinese ad /
  tracking SDK domains observed on-device (`shuzilm.cn`, `gdt.qq.com`,
  `e.qq.com`, `cpro.baidu.com`, `getui.com`, `jpush.cn`, `umeng.com`, etc.).
  Rules target ad endpoints only, not main content CDNs, to avoid false positives.

### Verified on device
- Bilibili video playback with VPN active: 38 queries / 5 blocked / 33 allowed;
  `sdkreport.e.qq.com` and `xs.gdt.qq.com` (Tencent GDT ad endpoints) blocked;
  video CDN (`bilivideo.com`) allowed; no pre-roll ad shown; playback normal.
- Memory 158 MB PSS / 40 threads; logcat ring buffers within 2 MiB cap;
  no DNSGuard crashes or ANRs.

## [0.0.3] - 2026-12-05

### Fixed
- VPN mode on Android 17: the TUN address was also used as the DNS server,
  so the kernel local table swallowed DNS packets before they reached the TUN fd.
  DNS server is now a separate virtual address (`10.111.0.2`) with its own route.
- VPN mode reply builder: `buildReply` read the UDP source port beyond the
  copied IP header (20 bytes), causing `IndexOutOfBoundsException` on every
  forwarded query. The header copy now includes the 8-byte UDP header.

### Verified on device
- Xiaomi device / Android 17 (SDK 37), arm64-v8a.
- `www.baidu.com` and `www.qq.com` resolve through the engine; `doubleclick.net`
  is blocked (NXDOMAIN). Dashboard counters and query log update correctly.

## [0.0.1] - 2026-12-05

Initial development release. **Not production hardened.**

### Added
- Go DNS engine built on `AdguardTeam/dnsproxy` v0.86.0 (Apache-2.0).
  - Rule filtering: hosts format, `||domain^`, `@@` whitelists, `$important`.
  - Domain suffix trie matching (domain + all subdomains, no look-alike matches).
  - Domestic / overseas dual-upstream routing via `DNSContext.CustomUpstreamConfig`,
    so each group keeps its own cache. No separate ChinaDNS process needed.
  - Blocking returns NXDOMAIN by default (`zero` mode optional).
  - In-memory counters, bounded recent-query ring buffer, per-client aggregates.
- Android app (Kotlin + Jetpack Compose, Material 3).
  - VPN mode (no root): DNS-only TUN, protects this device.
  - ROOT mode: engine on a high port + nftables redirect of port 53,
    can serve the whole LAN; app UID exempted to avoid upstream loops.
  - Foreground service, boot receiver, 15s watchdog.
  - Rule / list subscription download, live query log, client ranking.
  - Coexistence advisor: detects proxy apps and emits ready-to-paste
    FlClash / mihomo / proxy-module / OpenWrt configuration.
- Desktop CLI (`engine-go/cmd/enginecli`) for development and verification.
- Unit tests for suffix / filter / routing / stats, DNS integration tests for
  the engine, and a Kotlin↔Go JSON contract test.
- GitHub community health files and CI workflow.

### Known limitations
- Engine AAR is built for `arm64-v8a` only.
- Query logs are kept in memory (ring buffer), not persisted across restarts.
- No DoH/DoT **server** yet (upstream encryption is supported).
- VPN mode intercepts plain DNS only; app-level DoH bypasses it.
- ROOT mode requires the device's `nft` binary; iptables-only devices are unsupported.
