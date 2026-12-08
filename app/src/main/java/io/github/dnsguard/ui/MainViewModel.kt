package io.github.dnsguard.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.dnsguard.coexist.CoexistAdvisor
import io.github.dnsguard.data.ClientStat
import io.github.dnsguard.data.Counters
import io.github.dnsguard.data.EngineConfig
import io.github.dnsguard.data.QueryEntry
import io.github.dnsguard.data.RunMode
import io.github.dnsguard.data.SettingsRepository
import io.github.dnsguard.engine.EngineController
import io.github.dnsguard.root.RootGateway
import io.github.dnsguard.service.EngineService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class UiState(
    val running: Boolean = false,
    val mode: RunMode = RunMode.VPN,
    val port: Int = 5353,
    val addrs: List<String> = emptyList(),
    val counters: Counters = Counters(),
    val recent: List<QueryEntry> = emptyList(),
    val clients: List<ClientStat> = emptyList(),
    val ruleCount: Int = 0,
    val rulesText: String = "",
    val cnList: String = "",
    val gfwList: String = "",
    val config: EngineConfig = EngineConfig(),
    val lanServe: Boolean = false,
    val autostart: Boolean = false,
    val rootAvailable: Boolean = false,
    val advice: CoexistAdvisor.Advice? = null,
    val message: String = "",
    val busy: Boolean = false,
)

private const val POLL_INTERVAL_MS = 4_000L
private const val RECENT_LIMIT = 50

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = SettingsRepository(app)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        viewModelScope.launch {
            val mode = repo.mode.first()
            val port = repo.enginePort.first()
            _state.value = _state.value.copy(
                mode = mode,
                port = port,
                rulesText = repo.rulesText.first(),
                cnList = repo.cnList.first(),
                gfwList = repo.gfwList.first(),
                config = repo.config.first(),
                lanServe = repo.lanServe.first(),
                autostart = repo.autostart.first(),
                rootAvailable = RootGateway.isRootAvailable(),
            )
            refreshAdvice()
        }
        // NOTE: polling is started/stopped by the Activity's lifecycle observer.
        // Running it here unconditionally kept the process busy while the UI was in the
        // background: every 2 s it crossed JNI and JSON-decoded 100 log entries on the
        // main thread (viewModelScope dispatches on Main by default), which measured at
        // 33-43% of one core and caused dropped frames during video playback.
        startPolling()
    }

    private var pollJob: Job? = null

    /** Starts the status poll on a background dispatcher. Idempotent. */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                pollOnce()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    /** Stops polling. Called when the UI goes to the background. */
    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /**
     * One poll cycle. All engine calls are JNI + JSON decoding, so this must never run on
     * the main thread. The recent-log list is the expensive part; it is capped and only
     * refreshed when the engine is actually running.
     */
    private suspend fun pollOnce() {
        val running = EngineController.isRunning()
        val addrs = if (running) EngineController.listenAddrs() else emptyList()
        val counters = if (running) EngineController.counters() else _state.value.counters
        val recent = if (running) EngineController.recent(RECENT_LIMIT) else emptyList()
        val clients = if (running) EngineController.clients() else emptyList()
        val ruleCount = EngineController.ruleCount()
        _state.value = _state.value.copy(
            running = running,
            addrs = addrs,
            counters = counters,
            recent = recent,
            clients = clients,
            ruleCount = ruleCount,
        )
    }

    fun start() {
        EngineService.start(getApplication())
        _state.value = _state.value.copy(message = "已请求启动")
    }

    fun stop() {
        EngineService.stop(getApplication())
        _state.value = _state.value.copy(message = "已请求停止")
    }

    fun setMode(mode: RunMode) {
        viewModelScope.launch {
            repo.setMode(mode)
            _state.value = _state.value.copy(mode = mode)
            refreshAdvice()
        }
    }

    fun setLanServe(value: Boolean) {
        viewModelScope.launch {
            repo.setLanServe(value)
            _state.value = _state.value.copy(lanServe = value)
            refreshAdvice()
        }
    }

    fun setAutostart(value: Boolean) {
        viewModelScope.launch {
            repo.setAutostart(value)
            _state.value = _state.value.copy(autostart = value)
        }
    }

    fun setRulesText(text: String) {
        _state.value = _state.value.copy(rulesText = text)
    }

    fun applyRules() {
        viewModelScope.launch {
            val text = _state.value.rulesText
            repo.setRules(text)
            val n = EngineController.setRules(text)
            _state.value = _state.value.copy(message = "已应用 $n 条规则", ruleCount = n)
        }
    }

    fun applyRoutingLists() {
        viewModelScope.launch {
            repo.setCnList(_state.value.cnList)
            repo.setGfwList(_state.value.gfwList)
            val counts = EngineController.setRoutingLists(_state.value.cnList, _state.value.gfwList)
            _state.value = _state.value.copy(message = "分流列表：国内 ${counts.cn} / 国外 ${counts.gfw}")
        }
    }

    fun setCnList(text: String) { _state.value = _state.value.copy(cnList = text) }
    fun setGfwList(text: String) { _state.value = _state.value.copy(gfwList = text) }

    fun setConfig(config: EngineConfig) {
        viewModelScope.launch {
            repo.setConfig(config)
            _state.value = _state.value.copy(config = config, message = "配置已保存，重启引擎后生效")
        }
    }

    /** Downloads a rule/list subscription and puts it into the editor. */
    fun fetchUrl(url: String, target: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = "下载中…")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    conn.instanceFollowRedirects = true
                    conn.inputStream.bufferedReader().use { it.readText() }
                }
            }
            result.onSuccess { text ->
                when (target) {
                    "rules" -> _state.value = _state.value.copy(rulesText = text, message = "已下载 ${text.length} 字符，点「应用规则」生效")
                    "cn" -> _state.value = _state.value.copy(cnList = text, message = "已下载国内列表")
                    "gfw" -> _state.value = _state.value.copy(gfwList = text, message = "已下载国外列表")
                }
            }.onFailure {
                _state.value = _state.value.copy(message = "下载失败：${it.message}")
            }
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun resetStats() {
        EngineController.resetStats()
        _state.value = _state.value.copy(message = "统计已清零")
    }

    fun refreshAdvice() {
        val s = _state.value
        _state.value = s.copy(
            advice = CoexistAdvisor.analyze(getApplication(), s.port, s.lanServe),
        )
    }

    fun firewallDump(): String = RootGateway.dumpRules()
}
