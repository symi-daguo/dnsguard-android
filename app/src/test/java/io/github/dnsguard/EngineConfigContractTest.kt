package io.github.dnsguard

import io.github.dnsguard.data.Counters
import io.github.dnsguard.data.EngineConfig
import io.github.dnsguard.data.QueryEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Kotlin models are decoded from JSON produced by Go. These tests pin the
 * wire contract so a rename on either side fails loudly instead of silently
 * dropping fields.
 */
class EngineConfigContractTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun configFieldNamesMatchGoJsonTags() {
        val encoded = json.encodeToString(EngineConfig.serializer(), EngineConfig())
        val keys = json.parseToJsonElement(encoded).jsonObject.keys
        val expected = setOf(
            "listen", "cnUpstreams", "gfwUpstreams", "defaultUpstreams", "fallbacks",
            "bootstrap", "cacheEnabled", "cacheSizeBytes", "cacheMinTTL", "cacheMaxTTL",
            "blockMode", "enableEdns", "dnssec", "maxGoroutines", "upstreamMode",
            "timeoutSeconds", "ringCapacity",
        )
        assertEquals(expected, keys)
    }

    @Test
    fun countersDecodeFromGoPayload() {
        val payload = """
            {"total":10,"blocked":3,"allowed":7,"cn":4,"gfw":2,"defaultRoute":1,"cached":5,"errors":1}
        """.trimIndent()
        val c = json.decodeFromString(Counters.serializer(), payload)
        assertEquals(10L, c.total)
        assertEquals(3L, c.blocked)
        assertEquals(2L, c.gfw)
        assertEquals(5L, c.cached)
    }

    @Test
    fun queryEntryToleratesMissingOptionalFields() {
        val payload = """{"domain":"a.com","action":"block"}"""
        val e = json.decodeFromString(QueryEntry.serializer(), payload)
        assertEquals("a.com", e.domain)
        assertEquals("block", e.action)
        assertEquals("", e.upstream)
        assertTrue(!e.cached)
    }

    @Test
    fun unknownGoFieldsAreIgnored() {
        val payload = """{"total":1,"someFutureField":42}"""
        val c = json.decodeFromString(Counters.serializer(), payload)
        assertEquals(1L, c.total)
    }
}
