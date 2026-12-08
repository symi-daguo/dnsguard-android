package io.github.dnsguard.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "dnsguard_settings")

/** Persists user settings. Query logs stay in the engine ring buffer by design. */
class SettingsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private object Keys {
        val MODE = stringPreferencesKey("mode")
        val ENGINE_PORT = intPreferencesKey("engine_port")
        val CONFIG = stringPreferencesKey("engine_config")
        val RULES = stringPreferencesKey("rules_text")
        val CN_LIST = stringPreferencesKey("cn_list")
        val GFW_LIST = stringPreferencesKey("gfw_list")
        val AUTOSTART = booleanPreferencesKey("autostart")
        val LAN_SERVE = booleanPreferencesKey("lan_serve")
    }

    val mode: Flow<RunMode> = context.dataStore.data.map {
        runCatching { RunMode.valueOf(it[Keys.MODE] ?: RunMode.VPN.name) }.getOrDefault(RunMode.VPN)
    }

    val enginePort: Flow<Int> = context.dataStore.data.map { it[Keys.ENGINE_PORT] ?: 5353 }

    val autostart: Flow<Boolean> = context.dataStore.data.map { it[Keys.AUTOSTART] ?: false }

    val lanServe: Flow<Boolean> = context.dataStore.data.map { it[Keys.LAN_SERVE] ?: false }

    val config: Flow<EngineConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.CONFIG]?.let {
            runCatching { json.decodeFromString(EngineConfig.serializer(), it) }.getOrNull()
        } ?: EngineConfig()
    }

    val rulesText: Flow<String> = context.dataStore.data.map { it[Keys.RULES] ?: DEFAULT_RULES }
    val cnList: Flow<String> = context.dataStore.data.map { it[Keys.CN_LIST] ?: "" }
    val gfwList: Flow<String> = context.dataStore.data.map { it[Keys.GFW_LIST] ?: "" }

    suspend fun setMode(mode: RunMode) = context.dataStore.edit { it[Keys.MODE] = mode.name }
    suspend fun setEnginePort(port: Int) = context.dataStore.edit { it[Keys.ENGINE_PORT] = port }
    suspend fun setAutostart(value: Boolean) = context.dataStore.edit { it[Keys.AUTOSTART] = value }
    suspend fun setLanServe(value: Boolean) = context.dataStore.edit { it[Keys.LAN_SERVE] = value }

    suspend fun setConfig(config: EngineConfig) = context.dataStore.edit {
        it[Keys.CONFIG] = json.encodeToString(EngineConfig.serializer(), config)
    }

    suspend fun setRules(text: String) = context.dataStore.edit { it[Keys.RULES] = text }
    suspend fun setCnList(text: String) = context.dataStore.edit { it[Keys.CN_LIST] = text }
    suspend fun setGfwList(text: String) = context.dataStore.edit { it[Keys.GFW_LIST] = text }

    companion object {
        val DEFAULT_RULES = """
            # DNSGuard 内置规则：广告平台 / 追踪 SDK（不拦主站，避免误杀正常功能）
            ||doubleclick.net^
            ||googlesyndication.com^
            ||google-analytics.com^
            ||adservice.google.com^
            ||scorecardresearch.com^
            ||shuzilm.cn^
            ||getui.com^
            ||igexin.com^
            ||jpush.cn^
            ||umeng.com^
            ||umengcloud.com^
            ||friendsystems.com^
            ||gdt.qq.com^
            ||e.qq.com^
            ||cpro.baidu.com^
            ||pos.baidu.com^
            ||tanx.com^
            ||alimama.com^
            ||ad.sina.com.cn^
            ||ad.sohu.com^
            # 真机抓包：优酷 / 爱奇艺 / 字节系广告与追踪端点（不拦视频 CDN）
            ||adn-plus.com.cn^
            ||voiceads.cn^
            ||innoads.cn^
            ||adashx.ut.youku.com^
            ||funsdata.com.cn^
            ||snssdk.com^
            ||yunxish.com^
            ||ubixioe.com^
            ||hubcloud.com.cn^
            ||volces.com^
            ||amplitude.com^
            ||sentry.io^
            # v0.0.12 无会员真机抓包：广告 SDK / SSP / 贴片端点（不拦播放网关与 CDN）
            ||imp.ad.xelements.cn^
            ||mon.ad.xelements.cn^
            ||cad.youku.com^
            ||ykad-data.youku.com^
            ||adx-core.youku.com^
            ||yk-ssp.ad.youku.com^
            ||sdk.1rtb.net^
            ||sdk.beizi.biz^
            ||sdkg.fancyapi.com^
            ||t2.fancyapi.com^
            ||pangolin-sdk-toutiao.com^
            ||mobads.baidu.com^
            ||hc-ssp.sm.cn^
            ||sdk-log.partner.sm.cn^
            # 优酷广告 SDK / 广告段（社区规则；贴片视频走同域 CDN 无法去，但可削广告上游）
            # cibntv.net 是视频流 CDN，不能拦（2026-12-07 社区核对：拦了会播放异常）
            ||acs4baichuan.m.taobao.com^
            ||adsmind.ugdtimg.com^
            ||amdc.m.youku.com^
            ||apiv4-iyes.youku.com^
            ||iyes.youku.com^
            ||mc.atm.youku.com^
            ||nbsdk-baichuan.alicdn.com^
            ||pre-acs.youku.com^
            ||youku-acs.m.taobao.com^
            ||huichuan.sm.cn^
            ||huichuan-mc.sm.cn^
            # 2026-12-07 社区核对：广告/追踪（不碰播放 CDN 与 alibabadns 调度域）
            ||mmstat.com^
            ||qzs.gdtimg.com^
            ||ipv4.gdt.qq.com^
            ||win.gdt.qq.com^
            ||mi.gdt.qq.com^
            ||pgdt.ugdtimg.com^
            ||sdk.e.qq.com^
            ||adx-open-service.youku.com^
            ||nt-443-wagbridge.advertisement.alibaba-inc.com^
            ||image.9xsecndns.cn^
            # 爱奇艺 TV（银河奇异果）：仅拦广告反馈/投放子域。贴片视频走
            # *.inter.ptqy.gitv.tv（与正片同域）无法拦，禁止加整域规则。
            ||afdback.ptqy.gitv.tv^
            ||api-lequ.ptqy.gitv.tv^
            # 腾讯视频 TV（云视听极光）：社区规则 2026 核对。vv6 是广告专用视频域，
            # 正片走 vv.video.qq.com（务必保留，不可拦）。
            ||vv6.video.qq.com^
            ||pgdt.gtimg.cn^
            ||adsmind.gdtimg.com^
            ||info4.video.qq.com^
            ||info6.video.qq.com^
            ||otheve.beacon.qq.com^
            ||trace.video.qq.com^
            ||reachmax.cn^
            # 广告监测/归因（实测在腾讯视频冷启动中出现，与播放无关，可安全拦截）
            ||m.cn.miaozhen.com^
            ||miaozhen.com^
            ||rmonitor.qq.com^
            ||adsrvr.cn^
            ||h.trace.qq.com^
        """.trimIndent()
    }
}
