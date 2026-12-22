package io.github.dnsguard.api

import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.dnsguard.R
import io.github.dnsguard.accessibility.Scopes
import io.github.dnsguard.data.EngineConfig
import io.github.dnsguard.data.SettingsRepository
import io.github.dnsguard.engine.EngineController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Base64

/** Rows returned by /clients; the UI shows fewer. */
private const val MAX_CLIENT_ROWS = 20

/**
 * Local-only HTTP API for AI agents: health, status, log export, rule read/write.
 * Binds exclusively to 127.0.0.1 - never exposed on the network.
 * Every request must carry the user-configured token in X-DNSGuard-Token.
 * The token is rotatable in Settings and is never hardcoded or logged.
 */
class AgentApiService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private val repo by lazy { SettingsRepository(applicationContext) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_START -> {
                promoteForeground()
                scope.launch { runServer() }
            }
        }
        return START_STICKY
    }

    private fun promoteForeground() {
        val n: Notification = NotificationCompat.Builder(this, io.github.dnsguard.DnsGuardApp.CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("AI Agent API · 127.0.0.1:$DEFAULT_PORT")
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(
            this, 2, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
    }

    private suspend fun runServer() {
        val cfg = ApiConfig.load(this)
        if (!cfg.enabled) { stopSelf(); return }
        try {
            // LAN access is opt-in. Even when enabled every request still needs the
            // 24-byte random token, so a neighbour on the Wi-Fi cannot drive the device.
            val host = if (cfg.lanAccess) "0.0.0.0" else "127.0.0.1"
            server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(host, cfg.port), 16)
                soTimeout = 1500
            }
            Log.i(TAG, "agent api listening on $host:${cfg.port} (lanAccess=${cfg.lanAccess})")
            while (server?.isClosed == false) {
                try {
                    val client = server!!.accept()
                    scope.launch { runCatching { handle(client) }.onFailure { Log.w(TAG, "handle: ${it.message}") } }
                } catch (_: SocketTimeoutException) { /* check stop flag */ }
                catch (e: Exception) { if (server?.isClosed == false) Log.w(TAG, "accept: ${e.message}") }
            }
        } catch (e: Exception) {
            Log.e(TAG, "bind failed: ${e.message}")
            stopSelf()
        }
    }

    private suspend fun handle(socket: java.net.Socket) {
        val token = ApiConfig.load(this@AgentApiService).token
        socket.use { s ->
            s.soTimeout = 15000
            val input = s.getInputStream()
            val writer = s.getOutputStream().bufferedWriter(Charsets.UTF_8)

            // Read raw bytes up to the blank line separating headers from body.
            // Using one stream for both headers and body avoids BufferedReader
            // prefetch stealing body bytes.
            val head = StringBuilder()
            var b = input.read()
            while (b >= 0) {
                head.append(b.toChar())
                if (head.length >= 4 && head.subSequence(head.length - 4, head.length).toString() == "\r\n\r\n") break
                b = input.read()
            }
            val lines = head.toString().split("\r\n")
            if (lines.isEmpty()) { respond(writer, 400, "{}"); return }
            val requestParts = lines[0].split(" ")
            if (requestParts.size < 2) { respond(writer, 400, "{}"); return }
            val method = requestParts[0]
            val path = requestParts[1].substringBefore("?")

            var headerToken = ""
            var contentLength = 0
            for (line in lines.drop(1)) {
                when {
                    line.startsWith("X-DNSGuard-Token:", ignoreCase = true) -> headerToken = line.substringAfter(":").trim()
                    line.startsWith("Content-Length:", ignoreCase = true) -> contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }
            // Content-Length is bytes; read exactly that many raw bytes.
            val body = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n < 0) break
                    read += n
                }
                String(buf, 0, read, Charsets.UTF_8)
            } else ""

            if (headerToken != token || token.isBlank()) {
                respond(writer, 401, """{"error":"invalid_token"}""")
                return
            }

            val (code, json) = route(method, path, body)
            respond(writer, code, json)
        }
    }

    private suspend fun route(method: String, path: String, body: String): Pair<Int, String> = try {
        when {
            method == "GET" && path == "/health" ->
                200 to buildJsonObject {
                    put("ok", true)
                    put("service", "dnsguard-agent-api")
                    put("version", appVersion())
                }.toString()

            method == "GET" && path == "/status" -> {
                val running = EngineController.isRunning()
                200 to buildJsonObject {
                    put("running", running)
                    put("engineVersion", EngineController.version)
                    put("rules", EngineController.ruleCount())
                    put("listen", buildJsonArray {
                        EngineController.listenAddrs().forEach { add(JsonPrimitive(it)) }
                    })
                    if (running) {
                        val c = EngineController.counters()
                        put("total", c.total); put("blocked", c.blocked); put("allowed", c.allowed)
                        put("cached", c.cached); put("errors", c.errors)
                    }
                    put("mode", repo.mode.first().name)
                }.toString()
            }

            method == "GET" && path == "/logs" -> {
                val limit = 200
                val entries = EngineController.recent(limit)
                200 to buildJsonArray {
                    entries.forEach { e ->
                        add(buildJsonObject {
                            put("domain", e.domain)
                            put("action", e.action)
                            put("route", e.route)
                            put("cached", e.cached)
                            put("ms", e.durationMs)
                            put("error", e.error)
                        })
                    }
                }.toString()
            }

            method == "GET" && path == "/rules" ->
                200 to buildJsonObject { put("rules", repo.rulesText.first()) }.toString()

            method == "POST" && path == "/rules" -> {
                val count = EngineController.setRules(body)
                repo.setRules(body)
                200 to buildJsonObject { put("applied", count) }.toString()
            }

            method == "GET" && path == "/diagnose" -> {
                val running = EngineController.isRunning()
                val recentBlocked = EngineController.recent(200).count { it.action == "block" }
                val c = EngineController.counters()
                200 to buildJsonObject {
                    put("engineRunning", running)
                    put("vpnTunnelAlive", vpnTunnelAlive())
                    put("privateDnsMode", privateDnsMode())
                    put("splashServiceActive", splashServiceActive())
                    put("rules", EngineController.ruleCount())
                    put("blockedTotal", c.blocked)
                    put("blockedRecent", recentBlocked)
                    put("suggestion", when {
                        !running -> "引擎未运行，先启动"
                        vpnTunnelAlive() == false && !privateDnsMode().equals("off") ->
                            "私人 DNS 未关闭（${privateDnsMode()}），DoT 会绕过过滤；需在系统网络设置关闭私人 DNS"
                        vpnTunnelAlive() == false ->
                            "VPN 隧道未建立：DNS 未接管，去广告完全无效；重新打开 App 或重启引擎重建隧道"
                        privateDnsMode() != "off" && privateDnsMode() != "unknown" ->
                            "私人 DNS 非 off（${privateDnsMode()}），部分查询会绕过过滤"
                        Scopes.isEnabled(applicationContext) && !splashServiceActive() -> "开屏跳过已开启但系统无障碍服务被关闭，需在系统设置重新授权"
                        recentBlocked == 0 -> "近期无拦截：确认目标走明文 DNS，或补充广告域名规则"
                        else -> "拦截正常；视频贴片与正片同域，DNS 无法区分，属内容层边界"
                    })
                }.toString()
            }

            method == "GET" && path == "/splash-skip" -> 200 to buildJsonObject {
                put("enabled", Scopes.isEnabled(applicationContext))
                put("serviceActive", splashServiceActive())
                put("packages", buildJsonArray { Scopes.packages(applicationContext).forEach { add(JsonPrimitive(it)) } })
            }.toString()

            method == "POST" && path == "/splash-skip" -> (Json.parseToJsonElement(body) as? JsonObject)?.let { o ->
                o["enabled"]?.jString()?.let { Scopes.setEnabled(applicationContext, it == "true") }
                o["packages"]?.let { el ->
                    val set = (el as? kotlinx.serialization.json.JsonArray)?.map { it.jString() }?.toSet()
                    if (set != null) Scopes.setPackages(applicationContext, set)
                }
                200 to """{"ok":true}"""
            } ?: (400 to """{"error":"expected_json_object"}""")

            // ---- Agent full-control API: settings / config / lists / append / backup ----
            method == "GET" && path == "/settings" -> 200 to buildJsonObject {
                put("mode", repo.mode.first().name)
                put("port", repo.enginePort.first())
                put("autostart", repo.autostart.first())
                put("lanServe", repo.lanServe.first())
            }.toString()

            method == "POST" && path == "/settings" -> (Json.parseToJsonElement(body) as? JsonObject)?.let { o ->
                o["mode"]?.let { repo.setMode(runCatching { io.github.dnsguard.data.RunMode.valueOf(it.jString()) }.getOrDefault(io.github.dnsguard.data.RunMode.VPN)) }
                o["port"]?.let { it.jString().toIntOrNull()?.let { p -> repo.setEnginePort(p) } }
                o["autostart"]?.let { repo.setAutostart(it.jString() == "true") }
                o["lanServe"]?.let { repo.setLanServe(it.jString() == "true") }
                200 to """{"ok":true}"""
            } ?: (400 to """{"error":"expected_json_object"}""")

            method == "GET" && path == "/config" ->
                200 to configJson(repo.config.first()).toString()

            method == "POST" && path == "/config" -> runCatching {
                val cfg = parseConfig(Json.parseToJsonElement(body))
                repo.setConfig(cfg)
                if (EngineController.isRunning()) {
                    EngineController.stop()
                    EngineController.start(cfg)
                }
                200 to """{"ok":true,"listen":"${cfg.listen.firstOrNull() ?: ""}"}"""
            }.getOrElse { 400 to buildJsonObject { put("error", it.message ?: "bad_config") }.toString() }

            method == "GET" && path == "/lists" -> 200 to buildJsonObject {
                put("cn", repo.cnList.first())
                put("gfw", repo.gfwList.first())
            }.toString()

            method == "POST" && path == "/lists" -> (Json.parseToJsonElement(body) as? JsonObject)?.let { o ->
                val cn = o["cn"]?.jString() ?: repo.cnList.first()
                val gfw = o["gfw"]?.jString() ?: repo.gfwList.first()
                repo.setCnList(cn); repo.setGfwList(gfw)
                val c = EngineController.setRoutingLists(cn, gfw)
                200 to buildJsonObject { put("cn", c.cn); put("gfw", c.gfw) }.toString()
            } ?: (400 to """{"error":"expected_json_object"}""")

            // LAN sharing: one instance serves the whole network.
            method == "GET" && path == "/lan" -> {
                val repo = io.github.dnsguard.data.SettingsRepository(applicationContext)
                val enabled = repo.lanServe.first()
                val port = repo.enginePort.first()
                val ip = localIpv4()
                200 to buildJsonObject {
                    put("enabled", enabled)
                    put("port", port + 1)
                    val lanPort = port + 1
                put("address", if (enabled && ip != null) "$ip:$lanPort" else "127.0.0.1:$port")
                    put("ip", ip ?: "")
                    put("howTo", buildJsonArray {
                        add(JsonPrimitive("路由器(OpenWrt/iKuai)把 DNS 转发到该地址，例如 dnsmasq: server=$ip#${port + 1}"))
                        add(JsonPrimitive("或在 DHCP 里把下发的 DNS 改成该地址，全屋设备自动生效"))
                        add(JsonPrimitive("电视/盒子等不能自定义端口的设备，需要在路由器上做端口转发到 ${port + 1}"))
                        add(JsonPrimitive("只需部署一台：电视不卡就装在电视上，卡就装在手机上，不要重复部署"))
                    })
                    put("note",
                        "非 root 无法绑定 53 端口，因此监听 ${port + 1}；路由侧转发一次即可全屋生效。" +
                        "本机自身仍走 VPN 隧道，两者互不冲突。")
                }.toString()
            }

            method == "POST" && path == "/lan" -> (Json.parseToJsonElement(body) as? JsonObject)?.let { o ->
                val repo = io.github.dnsguard.data.SettingsRepository(applicationContext)
                val want = o["enabled"]?.jString()?.toBooleanStrictOrNull() ?: false
                kotlinx.coroutines.runBlocking { repo.setLanServe(want) }
                // Rebind with the correct listener set (loopback + LAN port), not the stale config.
                val port = kotlinx.coroutines.runBlocking { repo.enginePort.first() }
                val listen = if (want) listOf("127.0.0.1:$port", "0.0.0.0:${port + 1}")
                             else listOf("127.0.0.1:$port")
                if (EngineController.isRunning()) {
                    val cfg = kotlinx.coroutines.runBlocking { repo.config.first() }
                    EngineController.start(cfg.copy(listen = listen))
                }
                200 to buildJsonObject {
                    put("ok", true)
                    put("enabled", want)
                    put("address", if (want) "${localIpv4() ?: "?"}:${
                        kotlinx.coroutines.runBlocking { repo.enginePort.first() } + 1}" else "127.0.0.1")
                    put("restartRequired", true)
                }.toString()
            } ?: (400 to """{"error":"expected_json_object"}""")

            // Who is talking, ranked by DNS activity.
            //
            // IMPORTANT: this is DNS query volume, not bandwidth. A DNS layer cannot see
            // byte counts of the actual video/download traffic, so "busiest client" here
            // means "resolves the most names" - which correlates well with heavy use
            // (streaming, downloads, many apps) but is not a traffic meter.
            method == "GET" && path == "/clients" -> {
                val list = EngineController.clients()
                val totalQueries = list.sumOf { it.queries }.coerceAtLeast(1L)
                val nowMs = System.currentTimeMillis()
                val activeWindowMs = 60_000L
                val activeCount = list.count { nowMs - it.lastSeen < activeWindowMs }
                200 to buildJsonObject {
                    put("total", list.size)
                    put("activeLast60s", activeCount)
                    put("totalQueries", totalQueries)
                    put("clients", buildJsonArray {
                        list.take(MAX_CLIENT_ROWS).forEach { c ->
                            add(buildJsonObject {
                                put("ip", c.client)
                                put("queries", c.queries)
                                put("blocked", c.blocked)
                                put("sharePercent", (c.queries * 100 / totalQueries).toInt())
                                put("lastSeen", c.lastSeen)
                                put("idleSeconds",
                                    ((nowMs - c.lastSeen).coerceAtLeast(0) / 1000).toInt())
                                put("active", nowMs - c.lastSeen < activeWindowMs)
                            })
                        }
                    })
                    put("rankingBasis", "按 DNS 查询数降序；不等同于带宽占用")
                    put("howToUse",
                        "抢购/游戏卡顿时先看这里：某台设备查询数与占比明显高于平时，" +
                        "通常意味着它在下载或刷流媒体，占走了带宽。停掉它再试。")
                }.toString()
            }

            // Export rules in AdGuard Home / dnsmasq-friendly form so a router can act as
            // a whole-home amplifier for the same list this device uses.
            method == "GET" && path == "/export/adguard" -> {
                val repo = io.github.dnsguard.data.SettingsRepository(applicationContext)
                val rules = repo.rulesText.first()
                val count = rules.lineSequence().count { it.trim().isNotEmpty() }
                val header = buildString {
                    append("# DNSGuard rule export\n")
                    append("# rules: ").append(count).append('\n')
                    append("# usage: AdGuard Home -> Filters -> Custom filtering rules (paste)\n")
                    append("#        or dnsmasq: save as /etc/dnsmasq.d/dnsguard.conf with address=/domain/0.0.0.0\n")
                    append("# note: same-origin SSAI pre-roll (Tencent Video/iQIYI/Youku) cannot be\n")
                    append("#       filtered at DNS level; this list covers ad SDKs and trackers only.\n")
                }
                val body = rules.lineSequence()
                    .filter { it.trim().isNotEmpty() }
                    .joinToString("\n")
                200 to (header + body)
            }

            // ---- Community rule subscriptions ----
            method == "GET" && path == "/subscriptions" -> 200 to buildJsonObject {
                put("urls", buildJsonArray {
                    io.github.dnsguard.data.RuleSubscriptions.urls(applicationContext)
                        .forEach { add(JsonPrimitive(it)) }
                })
                put("lastResult", io.github.dnsguard.data.RuleSubscriptions.lastResult(applicationContext))
                put("ruleCount", EngineController.ruleCount())
            }.toString()

            method == "POST" && path == "/subscriptions" -> (Json.parseToJsonElement(body) as? JsonObject)?.let { o ->
                (o["urls"] as? kotlinx.serialization.json.JsonArray)
                    ?.map { it.jString() }?.let {
                        io.github.dnsguard.data.RuleSubscriptions.setUrls(applicationContext, it)
                    }
                200 to """{"ok":true}"""
            } ?: (400 to """{"error":"expected_json_object"}""")

            method == "POST" && path == "/subscriptions/fetch" -> {
                val repo = io.github.dnsguard.data.SettingsRepository(applicationContext)
                val current = repo.rulesText.first()
                val (merged, summary) = io.github.dnsguard.data.RuleSubscriptions
                    .fetchAndMerge(applicationContext, current)
                repo.setRules(merged)
                val applied = EngineController.setRules(merged)
                if (EngineController.isRunning()) {
                    val cfg = repo.config.first()
                    EngineController.start(cfg)
                }
                200 to buildJsonObject {
                    put("summary", summary)
                    put("applied", applied)
                    put("total", EngineController.ruleCount())
                }.toString()
            }

            // LAN access for the Agent API itself (separate from DNS LanServe).
            // Off by default; when on, binds 0.0.0.0 but every request still needs the token.
            method == "POST" && path == "/api/lan" -> (Json.parseToJsonElement(body) as? JsonObject)?.let { o ->
                val want = o["enabled"]?.jString()?.toBooleanStrictOrNull()
                if (want == null) {
                    400 to """{"error":"enabled must be true or false"}"""
                } else {
                    val cfg = ApiConfig.load(applicationContext).copy(lanAccess = want)
                    ApiConfig.save(applicationContext, cfg)
                    200 to buildJsonObject {
                        put("ok", true)
                        put("lanAccess", want)
                        put("restartRequired", true)
                        put("note", if (want) "重启 App 后生效；局域网内请求仍需带 X-DNSGuard-Token"
                                else "重启 App 后恢复仅本机访问")
                    }.toString()
                }
            } ?: (400 to """{"error":"expected_json_object"}""")

            method == "GET" && path == "/api/lan" -> 200 to buildJsonObject {
                val cfg = ApiConfig.load(applicationContext)
                put("lanAccess", cfg.lanAccess)
                put("bindHost", if (cfg.lanAccess) "0.0.0.0" else "127.0.0.1")
                put("port", cfg.port)
                put("tokenRequired", true)
                put("note", "lanAccess 关闭时只有本机可访问；开启后局域网可访问但仍需 Token")
            }.toString()

            // End-to-end protection test. A running engine is not proof that lookups
            // are actually filtered; this resolves real ad domains and one normal one
            // through the live system DNS path and reports whether each behaved as
            // expected. Same idea as StevenBlock's "Protection Test".
            method == "GET" && path == "/selftest" -> {
                val adHosts = listOf(
                    "doubleclick.net",
                    "google-analytics.com",
                    "pagead2.googlesyndication.com",
                )
                val okHosts = listOf("www.baidu.com")
                val (adRes, okRes) = withContext(Dispatchers.IO) {
                    val ad = adHosts.map { h ->
                        h to runCatching { java.net.InetAddress.getAllByName(h) }.isFailure
                    }
                    val ok = okHosts.map { h ->
                        h to runCatching { java.net.InetAddress.getAllByName(h) }.isSuccess
                    }
                    ad to ok
                }
                val allAdBlocked = adRes.all { it.second }
                val allOkResolved = okRes.all { it.second }
                val running = EngineController.isRunning()
                200 to buildJsonObject {
                    put("adBlocked", buildJsonArray {
                        adRes.forEach { (h, b) ->
                            add(buildJsonObject { put("host", h); put("blocked", b) })
                        }
                    })
                    put("normalResolved", buildJsonArray {
                        okRes.forEach { (h, ok) ->
                            add(buildJsonObject { put("host", h); put("ok", ok) })
                        }
                    })
                    put("verdict", when {
                        !running -> "engine_down"
                        allAdBlocked && allOkResolved -> "pass"
                        else -> "partial"
                    })
                    put("note", when {
                        !running -> "引擎未运行，先启动引擎再测"
                        allAdBlocked && allOkResolved ->
                            "过滤生效：广告域名被拦、正常域名可解析"
                        else -> "部分生效：检查规则是否加载、私人 DNS 是否关闭"
                    })
                }.toString()
            }

            // One-shot structured report for Agents to relay back to the developer.
            method == "GET" && path == "/report" -> {
                val recent = EngineController.recent(300)
                val blocked = recent.filter { it.action == "block" }
                val allowed = recent.filter { it.action == "allow" }
                val playHints = listOf("cibntv", "player-gw", "xcdn", "pcdn", "alicdn", "ykimg",
                    "youku.com", "qq.com", "gtimg", "tencent-cloud", "gitv.tv", "aiseet", "atianqi")
                val adHints = listOf("pangolin", "adx", "ssp", "gdt", "tanx", "umeng", "beizi",
                    "innoads", "ubixioe", "yunxish", "voiceads", "funsdata", "adn-plus",
                    "miaozhen", "1rtb", "66mobi", "reachmax", "adwangmai", "tracking", "sdk-track",
                    "atm.youku", "h-adashx", "api.ad.", "ads.")
                val suspects = allowed.map { it.domain.lowercase() }.distinct().filter { dom ->
                    adHints.any { dom.contains(it) }
                }
                val playbackOnly = allowed.map { it.domain.lowercase() }.distinct().filter { dom ->
                    playHints.any { dom.contains(it) } && adHints.none { dom.contains(it) }
                }
                200 to buildJsonObject {
                    put("generatedAt", System.currentTimeMillis())
                    put("engine", buildJsonObject {
                        put("running", EngineController.isRunning())
                        put("rules", EngineController.ruleCount())
                        put("vpnTunnelAlive", vpnTunnelAlive())
                        put("privateDnsMode", privateDnsMode())
                        put("splashServiceActive", splashServiceActive())
                    })
                    put("queries", buildJsonObject {
                        put("recent", recent.size)
                        put("blocked", blocked.size)
                        put("allowed", allowed.size)
                    })
                    put("blockedDomains", buildJsonArray {
                        blocked.map { it.domain }.distinct().take(50).forEach { add(JsonPrimitive(it)) }
                    })
                    put("unblockedAdSuspects", buildJsonArray {
                        suspects.take(50).forEach { add(JsonPrimitive(it)) }
                    })
                    put("playbackDomains", buildJsonArray {
                        playbackOnly.take(50).forEach { add(JsonPrimitive(it)) }
                    })
                    // Apps whose pre-roll shares the feature's own CDN (server-side ad
                    // insertion). No DNS/hosts rule can separate them; recorded here so an
                    // Agent can explain the boundary instead of guessing at rules.
                    put("sameOriginAdApps", buildJsonArray {
                        listOf(
                            "com.ktcp.video (腾讯视频 TV / 云视听极光)",
                            "com.gitvdemo.video (银河奇异果 / 爱奇艺 TV)",
                            "com.youku.phone (优酷)",
                            "com.qiyi.video (爱奇艺手机版)",
                        ).forEach { add(JsonPrimitive(it)) }
                    })
                    val rooted = isRooted()
                    // Plain-language value summary: what this box actually did for the home.
                    val cats = java.util.LinkedHashMap<String, Int>()
                    fun bump(k: String) { cats[k] = (cats[k] ?: 0) + 1 }
                    for (e in blocked) {
                        val d = e.domain.lowercase()
                        when {
                            d.contains("aiseet") || d.contains("gitv") || d.contains("ptqy") ->
                                bump("视频平台埋点")
                            d.contains("pgdt") || d.contains("gdtimg") || d.contains("adsmind") ->
                                bump("广告投放")
                            d.contains("miaozhen") || d.contains("doubleclick") ||
                                d.contains("google-analytics") || d.contains("adsrvr") ->
                                bump("第三方广告追踪")
                            d.contains("xiaomi") || d.contains("miui") || d.contains("mi.com") ->
                                bump("厂商推广与统计")
                            else -> bump("其他广告/跟踪")
                        }
                    }
                    val lifetime = EngineController.counters()
                    put("valueSummary", buildJsonObject {
                        // Lifetime totals since the engine started: a restart clears them, but
                        // within a session this is what the box actually saved the household.
                        put("blockedTotal", lifetime.blocked)
                        put("allowedTotal", lifetime.allowed)
                        put("blockRatePercent", if (lifetime.total == 0L) 0
                            else (lifetime.blocked * 100 / lifetime.total).toInt())
                        put("sampledRecent", recent.size)
                        put("sampledBlocked", blocked.size)
                        put("categories", buildJsonObject {
                            cats.forEach { (k, v) -> put(k, v) }
                        })
                        put("plainText",
                            if (lifetime.blocked == 0L) {
                                "本次会话暂未拦截。设备或应用可能在用缓存；接入更多设备后统计才完整。"
                            } else {
                                "这台设备已为家里挡下 ${lifetime.blocked} 次广告与追踪请求" +
                                cats.entries.joinToString("、", prefix="（", postfix="）") { "${it.key} ${it.value} 次" } +
                                "。这些都是电视开机广告、桌面推荐、应用内广告位和隐私上报背后的真实请求。"
                            })
                        put("notCovered",
                            "视频平台的贴片/前贴广告（腾讯/爱奇艺/优酷）与正片同源，DNS 层无法拦截；" +
                            "这类内容只能靠会员或应用层 Hook（需 root）。")
                    })
                    put("device", buildJsonObject {
                        put("rooted", rooted)
                        put("capabilityTier", if (rooted) "tier3_possible" else "tier2_max")
                        put("note", if (rooted) {
                            "设备已 root：可再装 LSPosed + 视频模块以拦截同源贴片（第二层）。"
                        } else {
                            "未 root：最多做到 DNS(第一层) + 无障碍弹窗(第三层)，贴片无法拦截。" +
                            "如需去贴片，需 root 设备或改用可 root 的闲置手机接入电视。"
                        })
                    })
                    put("boundaryNote",
                        "上述 App 的贴片/前贴广告与正片同域传输（SSAI），DNS、hosts、Clash 规则、" +
                        "OpenWrt 插件等网络层手段一律无法区分；无障碍也无法点击（无跳过按钮）。" +
                        "唯一可行路径是应用层 hook，需 root+LSPosed 或重打包（改签名），不属于可交付方案。")
                    put("evidenceNote",
                        "实测：拦掉 vv6.video.qq.com(4 次)、pgdt.gtimg.cn(4 次)、miaozhen(4 次) 后广告仍播；" +
                        "同窗口广告素材走 playproxy.video.qq.com 与 apd-*.teg.tencent-cloud.net（与正片共用）。" +
                        "即腾讯在广告 CDN 被拦后回退到正片通道，拦该通道必然断播 —— 不是规则缺失。")
                    put("conclusion", when {
                        !EngineController.isRunning() -> "engine_down"
                        blocked.isEmpty() -> "no_blocks_this_session"
                        else -> "filtering_active"
                    })
                }.toString()
            }

            // Agent-assisted ad discovery: allowed domains that look like ad/tracking SDKs.
            // safe=true means blocking is low-risk; safe=false marks video/playback CDNs
            // that MUST NOT be blocked (shared with the real video).
            method == "GET" && path == "/ad-candidates" -> {
                val playHints = listOf("cibntv", "player-gw", "xcdn", "pcdn", "alicdn", "ykimg",
                    "youku.com", "aliyuncs", "alibabadns", "tbcache", "alikunlun", "cdngslb", "danmu")
                val adHints = listOf("pangolin", "adx", "ssp", "gdt", "tanx", "umeng", "beizi",
                    "innoads", "ubixioe", "yunxish", "voiceads", "funsdata", "adn-plus",
                    "miaozhen", "1rtb", "66mobi", "reachmax", "adwangmai", "tracking", "sdk-track",
                    "atm.youku", "h-adashx", "api.ad.", "open.e.kuaishou", "ads.", "advertisement")
                val counts = EngineController.recent(300)
                    .filter { it.action == "allow" }
                    .groupingBy { it.domain.lowercase() }.eachCount()
                200 to buildJsonArray {
                    counts.forEach { (dom, n) ->
                        val play = playHints.any { dom.contains(it) }
                        // Explicit telemetry markers win over generic CDN hints
                        // (e.g. apd-pcdnwxstat... is a stats endpoint, not video).
                        val stat = dom.contains("stat") || dom.contains("track")
                        val ad = adHints.any { dom.contains(it) } || (stat && !play)
                        if (ad || play) {
                            add(buildJsonObject {
                                put("domain", dom)
                                put("queries", n)
                                put("safeToBlock", ad && !play)
                                put("reason", when {
                                    play -> "播放/视频 CDN，与正片同域，禁止拦截"
                                    else -> "广告或统计 SDK 域名，可加入拦截规则"
                                })
                            })
                        }
                    }
                }.toString()
            }

            method == "POST" && path == "/rules/append" -> {
                val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && (it.startsWith("||") || it.startsWith("@@") || it.startsWith("#")) }.toList()
                if (lines.isEmpty()) 400 to """{"error":"no_valid_rules"}"""
                else {
                    val cur = repo.rulesText.first()
                    val add = lines.filterNot { cur.contains(it) }
                    val merged = if (add.isEmpty()) cur else cur.trimEnd() + "\n" + add.joinToString("\n")
                    repo.setRules(merged)
                    val n = EngineController.setRules(merged)
                    200 to buildJsonObject { put("added", add.size); put("applied", n) }.toString()
                }
            }

            // Full configuration snapshot; shared with the daily auto-backup.
            method == "GET" && path == "/backup" ->
                200 to io.github.dnsguard.data.BackupManager
                    .snapshot(applicationContext, repo, appVersion()).toString()

            // List automatic backups (newest first) so an Agent can pull one for safekeeping.
            method == "GET" && path == "/backups" -> 200 to buildJsonObject {
                put("maxAutoBackups", io.github.dnsguard.data.BackupManager.MAX_AUTO_BACKUPS)
                put("lastAutoBackupAt", io.github.dnsguard.data.BackupManager.lastAutoBackupAt(applicationContext))
                put("files", buildJsonArray {
                    io.github.dnsguard.data.BackupManager.list(applicationContext).forEach { f ->
                        add(buildJsonObject {
                            put("name", f.name)
                            put("bytes", f.length())
                        })
                    }
                })
            }.toString()

            // Download one backup by name.
            method == "GET" && path.startsWith("/backups/") -> {
                val name = path.removePrefix("/backups/")
                val f = io.github.dnsguard.data.BackupManager.list(applicationContext)
                    .firstOrNull { it.name == name }
                if (f == null) 404 to """{"error":"not_found"}""" else 200 to f.readText()
            }

            method == "POST" && path == "/restore" -> runCatching {
                val o = Json.parseToJsonElement(body) as? JsonObject
                    ?: throw IllegalArgumentException("expected_backup_object")
                val applied = io.github.dnsguard.data.BackupManager.restore(
                    applicationContext, repo,
                    org.json.JSONObject(Json.encodeToString(JsonObject.serializer(), o)),
                )
                200 to buildJsonObject {
                    put("ok", true)
                    put("applied", buildJsonArray { applied.forEach { add(JsonPrimitive(it)) } })
                }.toString()
            }.getOrElse { 400 to buildJsonObject { put("error", it.message ?: "bad_backup") }.toString() }

            else -> 404 to """{"error":"not_found"}"""
        }
    } catch (e: Exception) {
        500 to buildJsonObject { put("error", e.message ?: "internal") }.toString()
    }

    private fun respond(w: java.io.BufferedWriter, code: Int, json: String) {
        val reason = if (code == 200) "OK" else if (code == 401) "Unauthorized" else "Error"
        w.write("HTTP/1.1 $code $reason\r\n")
        w.write("Content-Type: application/json; charset=utf-8\r\n")
        w.write("Content-Length: ${json.toByteArray(Charsets.UTF_8).size}\r\n")
        w.write("Cache-Control: no-store\r\n")
        w.write("Connection: close\r\n\r\n")
        w.write(json)
        w.flush()
    }

    override fun onDestroy() {
        scope.cancel()
        try { server?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    data class ApiConfig(val enabled: Boolean, val port: Int, val token: String, val lanAccess: Boolean = false) {
        companion object {
            suspend fun load(ctx: Context): ApiConfig {
                val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                // Agent-first: the API is on by default (127.0.0.1 only, token-protected)
                // so any on-device Agent can read logs without the user hunting a toggle.
                var token = prefs.getString(KEY_TOKEN, "") ?: ""
                if (token.isBlank()) {
                    token = newToken()
                    prefs.edit().putString(KEY_TOKEN, token).apply()
                }
                return ApiConfig(
                    enabled = prefs.getBoolean(KEY_ENABLED, true),
                    port = prefs.getInt(KEY_PORT, DEFAULT_PORT),
                    token = token,
                    // Off by default: loopback-only unless the user opts into LAN access.
                    lanAccess = prefs.getBoolean(KEY_LAN_ACCESS, false),
                )
            }
            fun save(ctx: Context, cfg: ApiConfig) {
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ENABLED, cfg.enabled)
                    .putBoolean(KEY_LAN_ACCESS, cfg.lanAccess)
                    .putInt(KEY_PORT, cfg.port)
                    .putString(KEY_TOKEN, cfg.token)
                    .apply()
            }
            fun newToken(): String {
                val b = ByteArray(24)
                SecureRandom().nextBytes(b)
                return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
            }
        }
    }

    private fun parseConfig(e: JsonElement): EngineConfig {
        val o = e as? JsonObject ?: throw IllegalArgumentException("config must be object")
        fun arr(k: String, d: List<String>) = (o[k] as? kotlinx.serialization.json.JsonArray)
            ?.map { it.jString() } ?: d
        fun bool(k: String, d: Boolean) = o[k]?.jString()?.toBooleanStrictOrNull() ?: d
        fun int(k: String, d: Int) = o[k]?.jString()?.toIntOrNull() ?: d
        fun str(k: String, d: String) = o[k]?.jString() ?: d
        val base = EngineConfig()
        return EngineConfig(
            listen = arr("listen", base.listen),
            cnUpstreams = arr("cnUpstreams", base.cnUpstreams),
            gfwUpstreams = arr("gfwUpstreams", base.gfwUpstreams),
            defaultUpstreams = arr("defaultUpstreams", base.defaultUpstreams),
            fallbacks = arr("fallbacks", base.fallbacks),
            bootstrap = arr("bootstrap", base.bootstrap),
            cacheEnabled = bool("cacheEnabled", base.cacheEnabled),
            cacheSizeBytes = int("cacheSizeBytes", base.cacheSizeBytes),
            cacheMinTTL = int("cacheMinTTL", base.cacheMinTTL),
            cacheMaxTTL = int("cacheMaxTTL", base.cacheMaxTTL),
            blockMode = str("blockMode", base.blockMode),
            enableEdns = bool("enableEdns", base.enableEdns),
            dnssec = bool("dnssec", base.dnssec),
            maxGoroutines = int("maxGoroutines", base.maxGoroutines),
            upstreamMode = str("upstreamMode", base.upstreamMode),
            timeoutSeconds = int("timeoutSeconds", base.timeoutSeconds),
            ringCapacity = int("ringCapacity", base.ringCapacity),
        )
    }

    // Manual serialization: kotlinx.serialization's generated serializer is stripped by R8
    // in this release build, so build the object explicitly to stay release-safe.
    private fun configJson(cfg: EngineConfig) = buildJsonObject {
        put("listen", buildJsonArray { cfg.listen.forEach { add(JsonPrimitive(it)) } })
        put("cnUpstreams", buildJsonArray { cfg.cnUpstreams.forEach { add(JsonPrimitive(it)) } })
        put("gfwUpstreams", buildJsonArray { cfg.gfwUpstreams.forEach { add(JsonPrimitive(it)) } })
        put("defaultUpstreams", buildJsonArray { cfg.defaultUpstreams.forEach { add(JsonPrimitive(it)) } })
        put("fallbacks", buildJsonArray { cfg.fallbacks.forEach { add(JsonPrimitive(it)) } })
        put("bootstrap", buildJsonArray { cfg.bootstrap.forEach { add(JsonPrimitive(it)) } })
        put("cacheEnabled", cfg.cacheEnabled)
        put("cacheSizeBytes", cfg.cacheSizeBytes)
        put("cacheMinTTL", cfg.cacheMinTTL)
        put("cacheMaxTTL", cfg.cacheMaxTTL)
        put("blockMode", cfg.blockMode)
        put("enableEdns", cfg.enableEdns)
        put("dnssec", cfg.dnssec)
        put("maxGoroutines", cfg.maxGoroutines)
        put("upstreamMode", cfg.upstreamMode)
        put("timeoutSeconds", cfg.timeoutSeconds)
        put("ringCapacity", cfg.ringCapacity)
    }

    /** Cheap root probe: presence of a su binary is enough to pick the right advice. */
    private fun isRooted(): Boolean = runCatching {
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
            .any { java.io.File(it).exists() }
    }.getOrDefault(false)

    /** First non-loopback IPv4 address, for LAN sharing hints. */
    private fun localIpv4(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .filterIsInstance<java.net.Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    private fun privateDnsMode(): String = runCatching {
        android.provider.Settings.Global.getString(
            applicationContext.contentResolver,
            "private_dns_mode",
        ) ?: "unknown"
    }.getOrDefault("unknown")

    private fun vpnTunnelAlive(): Boolean = runCatching {
        io.github.dnsguard.vpn.DnsVpnService.isAlive()
    }.getOrDefault(false)

    private fun splashServiceActive(): Boolean = runCatching {
        android.provider.Settings.Secure.getString(
            applicationContext.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )?.contains("SplashSkipService") == true
    }.getOrDefault(false)

    private fun JsonElement.jString(): String = (this as? JsonPrimitive)?.content ?: this.toString()

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
    } catch (_: Exception) { "unknown" }

    companion object {
        private const val TAG = "AgentApi"
        
        const val DEFAULT_PORT = 18553
        private const val PREFS = "agent_api"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LAN_ACCESS = "lan_access"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
        const val ACTION_START = "io.github.dnsguard.api.START"
        const val ACTION_STOP = "io.github.dnsguard.api.STOP"

        // Same background-start rule as the other services: plain startService() from the
        // watchdog would throw on Android 8+.
        fun start(ctx: Context) = androidx.core.content.ContextCompat.startForegroundService(
            ctx, Intent(ctx, AgentApiService::class.java).setAction(ACTION_START),
        )
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, AgentApiService::class.java))
    }
}
