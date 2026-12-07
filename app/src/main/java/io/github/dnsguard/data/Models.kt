package io.github.dnsguard.data

import kotlinx.serialization.Serializable

/** Mirrors core.Config in engine-go. Field names must match the Go JSON tags. */
@Serializable
data class EngineConfig(
    val listen: List<String> = listOf("127.0.0.1:5353"),
    val cnUpstreams: List<String> = listOf("223.5.5.5:53", "119.29.29.29:53"),
    val gfwUpstreams: List<String> = listOf("https://dns.google/dns-query"),
    val defaultUpstreams: List<String> = listOf("223.5.5.5:53", "119.29.29.29:53"),
    val fallbacks: List<String> = listOf("223.5.5.5:53"),
    val bootstrap: List<String> = listOf("223.5.5.5:53"),
    val cacheEnabled: Boolean = true,
    val cacheSizeBytes: Int = 4 * 1024 * 1024,
    val cacheMinTTL: Int = 60,
    val cacheMaxTTL: Int = 3600,
    val blockMode: String = "nxdomain",
    val enableEdns: Boolean = false,
    val dnssec: Boolean = false,
    val maxGoroutines: Int = 512,
    val upstreamMode: String = "load_balance",
    val timeoutSeconds: Int = 5,
    val ringCapacity: Int = 2000,
)

@Serializable
data class Counters(
    val total: Long = 0,
    val blocked: Long = 0,
    val allowed: Long = 0,
    val cn: Long = 0,
    val gfw: Long = 0,
    val defaultRoute: Long = 0,
    val cached: Long = 0,
    val errors: Long = 0,
)

@Serializable
data class QueryEntry(
    val time: Long = 0,
    val client: String = "",
    val domain: String = "",
    val qtype: String = "",
    val action: String = "",
    val route: String = "",
    val upstream: String = "",
    val durationMs: Double = 0.0,
    val cached: Boolean = false,
    val error: String = "",
)

@Serializable
data class ClientStat(
    val client: String = "",
    val queries: Long = 0,
    val blocked: Long = 0,
    val lastSeen: Long = 0,
)

@Serializable
data class RoutingCounts(val cn: Int = 0, val gfw: Int = 0)

/** How DNS traffic reaches the engine. */
enum class RunMode { VPN, ROOT }
