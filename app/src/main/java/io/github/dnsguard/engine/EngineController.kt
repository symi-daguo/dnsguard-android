package io.github.dnsguard.engine

import io.github.dnsguard.data.ClientStat
import io.github.dnsguard.data.Counters
import io.github.dnsguard.data.EngineConfig
import io.github.dnsguard.data.QueryEntry
import io.github.dnsguard.data.RoutingCounts
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import mobile.Mobile

/**
 * Thin wrapper around the gomobile-generated engine bindings.
 * All heavy lifting happens in Go; this class only marshals JSON.
 */
object EngineController {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val stringList = ListSerializer(String.serializer())
    private val queryList = ListSerializer(QueryEntry.serializer())
    private val clientList = ListSerializer(ClientStat.serializer())

    val version: String get() = Mobile.version()

    fun start(config: EngineConfig): Result<Unit> = runCatching {
        Mobile.start(json.encodeToString(EngineConfig.serializer(), config))
    }

    fun stop(): Result<Unit> = runCatching { Mobile.stop() }

    fun isRunning(): Boolean = runCatching { Mobile.isRunning() }.getOrDefault(false)

    fun listenAddrs(): List<String> =
        runCatching { json.decodeFromString(stringList, Mobile.listenAddrs()) }.getOrDefault(emptyList())

    fun tcpListenAddrs(): List<String> =
        runCatching { json.decodeFromString(stringList, Mobile.tcpListenAddrs()) }.getOrDefault(emptyList())

    fun setRules(text: String): Int = runCatching { Mobile.setRules(text).toInt() }.getOrDefault(0)

    fun setRoutingLists(cn: String, gfw: String): RoutingCounts = runCatching {
        json.decodeFromString(RoutingCounts.serializer(), Mobile.setRoutingLists(cn, gfw))
    }.getOrDefault(RoutingCounts())

    fun ruleCount(): Int = runCatching { Mobile.ruleCount().toInt() }.getOrDefault(0)

    fun counters(): Counters = runCatching {
        json.decodeFromString(Counters.serializer(), Mobile.statsJson())
    }.getOrDefault(Counters())

    fun recent(limit: Int): List<QueryEntry> =
        runCatching { json.decodeFromString(queryList, Mobile.recentJson(limit.toLong())) }.getOrDefault(emptyList())

    fun clients(): List<ClientStat> =
        runCatching { json.decodeFromString(clientList, Mobile.clientsJson()) }.getOrDefault(emptyList())

    fun resetStats() { runCatching { Mobile.resetStats() }.getOrDefault(Unit) }
}
