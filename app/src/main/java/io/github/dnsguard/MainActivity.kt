package io.github.dnsguard

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dnsguard.data.RunMode
import io.github.dnsguard.api.AgentApiService
import io.github.dnsguard.engine.EngineController
import io.github.dnsguard.ui.Ds
import io.github.dnsguard.ui.GlassBackdrop
import io.github.dnsguard.ui.MainViewModel
import io.github.dnsguard.ui.UiState
import io.github.dnsguard.ui.glassCard

class MainActivity : ComponentActivity() {

    /** Set when the VPN permission dialog was opened by auto-recovery, not by a button tap. */
    private var pendingAutoStart = false

    override fun onResume() {
        super.onResume()
        if (!pendingAutoStart) return
        // Back from the VPN permission dialog: start only if the grant is now in place.
        if (android.net.VpnService.prepare(this) == null) {
            pendingAutoStart = false
            lifecycleScope.launch {
                io.github.dnsguard.service.EngineService.start(this@MainActivity)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // If autostart was enabled but the engine was killed (MIUI/low-memory),
        // bring it back as soon as the app process is alive again.
        lifecycleScope.launch {
            val s = io.github.dnsguard.data.SettingsRepository(this@MainActivity)
            if (s.autostart.first()) {
                val engineUp = io.github.dnsguard.engine.EngineController.isRunning()
                // In VPN mode a live engine with a dead tunnel filters nothing; restart the
                // service so boot() re-establishes the tunnel too.
                val vpnDown = s.mode.first() == io.github.dnsguard.data.RunMode.VPN &&
                    !io.github.dnsguard.vpn.DnsVpnService.isAlive()
                if (!engineUp || vpnDown) {
                    // In VPN mode the tunnel needs a live permission grant; prepare() returns
                    // an Intent when it is missing (e.g. after force-stop on MIUI). Launch the
                    // system dialog instead of failing silently inside the service.
                    if (s.mode.first() == io.github.dnsguard.data.RunMode.VPN) {
                        val prepare = android.net.VpnService.prepare(this@MainActivity)
                        if (prepare != null) {
                            // Permission was lost; show the system dialog. onResume picks it up.
                            pendingAutoStart = true
                            startActivity(prepare)
                            return@launch
                        }
                    }
                    io.github.dnsguard.service.EngineService.start(this@MainActivity)
                }
            }
        }
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = Ds.InkDeep) {
                    App()
                }
            }
        }
    }
}

private data class TabItem(val title: String, val icon: ImageVector, val index: Int)

/** Shows only the first 4 characters; enough to recognise a token, useless to a bystander. */
private fun maskToken(token: String): String =
    if (token.length <= 4) "••••" else token.take(4) + "•".repeat(20)

@Composable
private fun App(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()

    // Poll only while the UI is visible. Without this the status loop kept crossing JNI and
    // decoding log JSON every couple of seconds in the background, costing ~40% of one core
    // on TV hardware and causing dropped frames during playback.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> vm.startPolling()
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> vm.stopPolling()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var tab by remember { mutableIntStateOf(0) }
    val startFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { startFocus.requestFocus() } }
    val context = androidx.compose.ui.platform.LocalContext.current

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> if (result.resultCode == Activity.RESULT_OK) vm.start() }

    val tabs = listOf(
        TabItem("仪表盘", Icons.Filled.Speed, 0),
        TabItem("查询日志", Icons.Filled.History, 1),
        TabItem("规则", Icons.AutoMirrored.Filled.Rule, 2),
        TabItem("设置", Icons.Filled.Settings, 3),
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        val tv = maxWidth >= 1280.dp && maxHeight < 900.dp
        val contentW = if (tv) 1180.dp else if (wide) 920.dp else maxWidth

        GlassBackdrop()

        Row(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(if (tv) Ds.SpLg else Ds.SpMd),
            horizontalArrangement = Arrangement.Center,
        ) {
            if (wide) {
                Rail(
                    tabs = tabs,
                    selected = tab,
                    onSelect = { tab = it },
                    modifier = Modifier
                        .width(if (tv) 200.dp else 168.dp)
                        .fillMaxHeight(),
                )
                Spacer(Modifier.width(Ds.SpLg))
            }

            Column(
                modifier = Modifier
                    .widthIn(max = contentW)
                    .weight(1f, fill = false)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BrandHeader(state = state, compact = wide)

                if (!wide) {
                    TabStrip(
                        tabs = tabs,
                        selected = tab,
                        onSelect = { tab = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Ds.SpMd),
                    )
                }

                ControlBar(
                    state = state,
                    wide = wide,
                    onStart = {
                        if (state.mode == RunMode.VPN) {
                            val prepare = VpnService.prepare(context)
                            if (prepare != null) vpnLauncher.launch(prepare) else vm.start()
                        } else vm.start()
                    },
                    onStop = { vm.stop() },
                    startFocus = startFocus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Ds.SpMd),
                )

                if (state.message.isNotEmpty()) {
                    Text(
                        state.message,
                        color = Ds.GoldLight,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = Ds.SpSm),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = Ds.SpMd),
                ) {
                    when (tab) {
                        0 -> Dashboard(state, vm, wide)
                        1 -> QueryLog(state)
                        2 -> Rules(state, vm)
                        3 -> Settings(state, vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandHeader(state: UiState, compact: Boolean) {
    val pulse by animateFloatAsState(if (state.running) 1f else 0.55f, label = "pulse")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "全真派专属",
            color = Ds.Text,
            fontSize = if (compact) 23.sp else 26.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 3.sp,
        )
        Text(
            text = "DAGUO  ·  DNSGUARD",
            color = Ds.Gold,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 2.sp,
        )
        Spacer(Modifier.height(Ds.SpSm))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .glassCard(shape = RoundedCornerShape(999.dp), borderColor = Ds.StrokeGold)
                .padding(horizontal = Ds.SpMd, vertical = Ds.SpXs),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (state.running) Ds.Green else Ds.TextMuted)
                    .alpha(pulse),
            )
            Spacer(Modifier.width(Ds.SpSm))
            Text(
                text = if (state.running) "引擎运行中 · ${state.addrs.firstOrNull() ?: "本地"}"
                       else "引擎未运行",
                color = Ds.TextMuted,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun ControlBar(
    state: UiState,
    wide: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    startFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Ds.SpMd)) {
        GlassButton(
            label = if (state.running) "重启引擎" else "启动引擎",
            icon = if (state.running) Icons.Filled.Refresh else Icons.Filled.PlayArrow,
            primary = true,
            onClick = onStart,
            focusRequester = startFocus,
            modifier = Modifier.weight(1f),
        )
        GlassButton(
            label = "停止",
            icon = Icons.Filled.Pause,
            primary = false,
            onClick = onStop,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun GlassButton(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.02f else 1f, label = "scale")
    val bg = if (primary) {
        Brush.horizontalGradient(listOf(Ds.Gold, Color(0xFFB8863C)))
    } else {
        Brush.horizontalGradient(listOf(Ds.GlassStrong, Ds.Glass))
    }
    Row(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(Ds.RadiusM))
            .background(bg)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) Ds.GoldLight else if (primary) Ds.GoldDim else Ds.Stroke,
                RoundedCornerShape(Ds.RadiusM),
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.DirectionCenter)) {
                    onClick(); true
                } else false
            }
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = Ds.SpMd, vertical = Ds.SpSm),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (primary) Ds.InkDeep else Ds.Gold, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Ds.SpSm))
        Text(label, color = if (primary) Ds.InkDeep else Ds.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun TabStrip(
    tabs: List<TabItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
        tabs.forEachIndexed { i, item ->
            TabChip(item, i == selected, onSelect, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Rail(
    tabs: List<TabItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
        tabs.forEachIndexed { i, item ->
            TabChip(item, i == selected, onSelect, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun TabChip(item: TabItem, selected: Boolean, onSelect: (Int) -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        if (selected) Ds.GoldDim else if (focused) Ds.GlassStrong else Ds.Glass,
        label = "tabBg",
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(Ds.RadiusM))
            .background(bg)
            .border(
                if (focused || selected) 1.dp else 0.dp,
                if (focused) Ds.GoldLight else Ds.GoldDim,
                RoundedCornerShape(Ds.RadiusM),
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.DirectionCenter)) {
                    onSelect(item.index); true
                } else false
            }
            .clickable { onSelect(item.index) }
            .heightIn(min = 72.dp)
            .padding(vertical = Ds.SpSm, horizontal = Ds.SpXs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(item.icon, contentDescription = null, tint = if (selected) Ds.GoldLight else Ds.TextMuted, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(Ds.SpXs))
        Text(item.title, color = if (selected) Ds.Text else Ds.TextMuted, fontSize = 12.sp)
    }
}

@Composable
private fun Dashboard(state: UiState, vm: MainViewModel, wide: Boolean) {
    val c = state.counters
    val metrics = listOf(
        "总查询" to c.total.toString(),
        "已拦截" to c.blocked.toString(),
        "已放行" to c.allowed.toString(),
        "缓存命中" to c.cached.toString(),
    )
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Ds.SpSm),
    ) {
        MetricGrid(metrics, wide)

        Row(horizontalArrangement = Arrangement.spacedBy(Ds.SpMd)) {
            MiniAction("规则 ${state.ruleCount}", Icons.Filled.Gavel, Modifier.weight(1f)) { }
            MiniAction(
                "清零统计", Icons.Filled.Refresh, Modifier.weight(1f),
                onClick = { vm.resetStats() },
            )
        }

        InfoCard("路由分布", "国内 ${c.cn}   国外 ${c.gfw}   默认 ${c.defaultRoute}   错误 ${c.errors}")

        if (state.clients.isNotEmpty()) {
            // Ranked by DNS query volume. This is an activity signal, not a bandwidth meter:
            // the DNS layer never sees the byte counts of video or download traffic.
            val totalQ = state.clients.sumOf { it.queries }.coerceAtLeast(1L)
            val rows = state.clients.take(6).map { c ->
                val share = (c.queries * 100 / totalQ).toInt()
                val pct = share.toString().padStart(3)
                "$pct%  ${c.client.padEnd(15)} 查询 ${c.queries} 拦截 ${c.blocked}"
            }.joinToString("\n")
            InfoCard(
                "客户端排行（按 DNS 查询量；非带宽）",
                rows + "\n\n某台设备查询量明显偏高时，通常意味着它在下载或刷视频，\n抢购/游戏卡顿可先停掉它。",
                monospace = true,
            )
        }

        var adviceExpanded by remember { mutableStateOf(false) }
        state.advice?.let { advice ->
            InfoCard(
                "共存与避坑",
                if (adviceExpanded) advice.notes.joinToString("\n") { "- $it" }
                else "${advice.notes.firstOrNull() ?: "无特殊提示"}  （轻触展开全部 ${advice.notes.size} 条）",
                modifier = Modifier.clickable { adviceExpanded = !adviceExpanded },
            )
        }
    }
}

@Composable
private fun MetricGrid(metrics: List<Pair<String, String>>, wide: Boolean) {
    val cols = if (wide) 4 else 2
    val rows = metrics.chunked(cols)
    Column(verticalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
                row.forEach { (label, value) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .glassCard(shape = RoundedCornerShape(Ds.RadiusM))
                            .heightIn(min = 92.dp)
                            .padding(Ds.SpSm),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(label, color = Ds.TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(Ds.SpXs))
                        Text(
                            value,
                            color = if (label == "已拦截") Ds.Gold else Ds.Text,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Default,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(Ds.RadiusM))
            .background(Ds.Glass)
            .border(if (focused) 2.dp else 1.dp, if (focused) Ds.Gold else Ds.Stroke, RoundedCornerShape(Ds.RadiusM))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.DirectionCenter)) { onClick(); true } else false
            }
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = Ds.SpXs, vertical = Ds.SpSm),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Ds.Gold, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Ds.SpXs))
        Text(label, color = Ds.Text, fontSize = 12.sp)
    }
}

@Composable
private fun InfoCard(
    title: String,
    body: String,
    monospace: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .glassCard(shape = RoundedCornerShape(Ds.RadiusM))
            .padding(Ds.SpMd),
    ) {
        Text(title, color = Ds.Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(Ds.SpSm))
        Text(
            body,
            color = Ds.TextMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        )
    }
}

@Composable
private fun QueryLog(state: UiState) {
    if (state.recent.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.History, contentDescription = null, tint = Ds.GoldDim, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(Ds.SpMd))
                Text("暂无查询记录", color = Ds.TextMuted, fontSize = 14.sp)
            }
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
        items(state.recent) { e ->
            val blocked = e.action == "block"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassCard(shape = RoundedCornerShape(Ds.RadiusS))
                    .padding(Ds.SpSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (blocked) Icons.Filled.Block else Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = if (blocked) Ds.Red else Ds.Green,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(Ds.SpSm))
                Text(
                    e.domain,
                    color = if (blocked) Ds.Text else Ds.TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${e.durationMs.toInt()}ms",
                    color = Ds.TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun Rules(state: UiState, vm: MainViewModel) {
    var url by remember { mutableStateOf("") }
    var allowDomain by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Ds.SpMd),
    ) {
        InfoCard("规则状态", "已加载 ${state.ruleCount} 条 · 支持 hosts / AdGuard 语法")
        GlassField(url, { url = it }, "订阅 URL", 1)
        Row(horizontalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
            MiniAction("下载规则", Icons.Filled.Dns, Modifier.weight(1f)) { vm.fetchUrl(url, "rules") }
            MiniAction("国外列表", Icons.Filled.Dns, Modifier.weight(1f)) { vm.fetchUrl(url, "gfw") }
            MiniAction("国内列表", Icons.Filled.Dns, Modifier.weight(1f)) { vm.fetchUrl(url, "cn") }
        }
        // 白名单：引擎已支持 @@ 语法，输入域名即追加规则，无需改引擎。
        GlassField(allowDomain, { allowDomain = it }, "白名单域名（放行，如 www.example.com）", 1)
        MiniAction("加入白名单", Icons.Filled.CheckCircle, Modifier.fillMaxWidth()) {
            val d = allowDomain.trim().removePrefix("@@||").removeSuffix("^")
            if (d.isNotEmpty() && d.matches(Regex("[A-Za-z0-9.-]+"))) {
                val line = "@@||$d^"
                if (!state.rulesText.contains(line)) {
                    vm.setRulesText(state.rulesText.trimEnd() + "\n$line")
                    vm.applyRules()
                }
                allowDomain = ""
            }
        }
        GlassField(state.rulesText, { vm.setRulesText(it) }, "拦截规则", 6)
        MiniAction("应用规则", Icons.Filled.CheckCircle, Modifier.fillMaxWidth()) { vm.applyRules() }
    }
}

@Composable
private fun Settings(state: UiState, vm: MainViewModel) {
    val cfg = state.config
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Ds.SpMd),
    ) {
        InfoCard("运行模式", if (state.mode == RunMode.ROOT) "ROOT 模式 · 可服务局域网" else "VPN 模式 · 可开全屋共享")
        Row(
            modifier = Modifier.fillMaxWidth().glassCard(shape = RoundedCornerShape(Ds.RadiusM)).padding(Ds.SpMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("开机自启", color = Ds.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = state.autostart,
                onCheckedChange = { vm.setAutostart(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = Ds.Gold, checkedTrackColor = Ds.GoldDim),
            )
        }
        // --- Splash ad skip (AccessibilityService, no root) ---
        val appCtx = androidx.compose.ui.platform.LocalContext.current
        var splashEnabled by remember {
            mutableStateOf(io.github.dnsguard.accessibility.Scopes.isEnabled(appCtx))
        }
        Row(
            modifier = Modifier.fillMaxWidth().glassCard(shape = RoundedCornerShape(Ds.RadiusM)).padding(Ds.SpMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("开屏跳过", color = Ds.Text, fontSize = 13.sp)
                Text("需系统无障碍授权 · 自动点“跳过广告”", color = Ds.TextMuted, fontSize = 11.sp)
            }
            Switch(
                checked = splashEnabled,
                onCheckedChange = { on ->
                    splashEnabled = on
                    io.github.dnsguard.accessibility.Scopes.setEnabled(appCtx, on)
                    if (on) {
                        try {
                            appCtx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {}
                    }
                },
                colors = SwitchDefaults.colors(checkedThumbColor = Ds.Gold, checkedTrackColor = Ds.GoldDim),
            )
        }
        InfoCard("开屏跳过说明", "仅对 优酷/腾讯/爱奇艺 生效；DNS 拦广告域名，无障碍点跳过按钮，两者互补。视频贴片属内容层，DNS 与无障碍都无法去除。")
        GlassField(cfg.cnUpstreams.joinToString("\n"), { vm.setConfig(cfg.copy(cnUpstreams = it.lines().filter { s -> s.isNotBlank() })) }, "国内上游", 2)
        GlassField(cfg.gfwUpstreams.joinToString("\n"), { vm.setConfig(cfg.copy(gfwUpstreams = it.lines().filter { s -> s.isNotBlank() })) }, "国外上游", 1)
        InfoCard("拦截响应", cfg.blockMode)

        // --- AI Agent API (localhost only, rotatable token) ---
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var apiEnabled by remember { mutableStateOf(false) }
        var apiToken by remember { mutableStateOf("") }
        var apiPort by remember { mutableStateOf(AgentApiService.DEFAULT_PORT) }
        LaunchedEffect(Unit) {
            val c = AgentApiService.ApiConfig.load(ctx)
            apiEnabled = c.enabled; apiToken = c.token; apiPort = c.port
        }
        // The token is masked on screen: a TV is a shared display, and the settings page is
        // often visible to whoever walks past. "复制 Token" still puts the real value on the
        // clipboard when it is actually needed.
        InfoCard(
            "AI 调试接口",
            if (apiEnabled) "已开启 · 127.0.0.1:$apiPort\nToken: ${maskToken(apiToken)}（如需完整值请用「复制 Token」）"
            else "未开启 · 开启后供本机 AI Agent 调用，导出日志与补齐规则",
        )
        Row(
            modifier = Modifier.fillMaxWidth().glassCard(shape = RoundedCornerShape(Ds.RadiusM)).padding(Ds.SpMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("启用 API", color = Ds.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = apiEnabled,
                onCheckedChange = { on ->
                    apiEnabled = on
                    if (on && apiToken.isBlank()) apiToken = AgentApiService.ApiConfig.newToken()
                    AgentApiService.ApiConfig.save(ctx, AgentApiService.ApiConfig(on, apiPort, apiToken))
                    if (on) AgentApiService.start(ctx) else AgentApiService.stop(ctx)
                },
                colors = SwitchDefaults.colors(checkedThumbColor = Ds.Gold, checkedTrackColor = Ds.GoldDim),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Ds.SpSm)) {
            MiniAction("复制 Token", Icons.Filled.Dns, Modifier.weight(1f)) {
                if (apiToken.isNotBlank()) {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("dnsguard_token", apiToken))
                }
            }
            MiniAction("更换 Token", Icons.Filled.Refresh, Modifier.weight(1f)) {
                apiToken = AgentApiService.ApiConfig.newToken()
                AgentApiService.ApiConfig.save(ctx, AgentApiService.ApiConfig(apiEnabled, apiPort, apiToken))
            }
        }
    }
}

@Composable
private fun GlassField(value: String, onChange: (String) -> Unit, label: String, lines: Int) {
    val single = lines <= 1
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, color = Ds.TextMuted, fontSize = 12.sp) },
        minLines = lines,
        maxLines = if (single) 1 else Int.MAX_VALUE,
        singleLine = single,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (single) 56.dp else 0.dp),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedTextColor = Ds.Text,
            unfocusedTextColor = Ds.TextMuted,
            focusedBorderColor = Ds.Gold,
            unfocusedBorderColor = Ds.Stroke,
            cursorColor = Ds.Gold,
            focusedContainerColor = Ds.Glass,
            unfocusedContainerColor = Ds.Glass,
        ),
        textStyle = androidx.compose.ui.text.TextStyle(
            color = Ds.Text,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            fontFamily = FontFamily.Monospace,
        ),
    )
}
