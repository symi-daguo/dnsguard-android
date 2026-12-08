package io.github.dnsguard.data

import android.content.Context
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Community rule subscriptions. A static rule set can never keep up with ad SDK churn,
 * so we pull maintained lists (AdGuard syntax / hosts) and merge them locally.
 *
 * Merging keeps the built-in rules and only appends, so a bad fetch can never wipe
 * the user's own entries.
 */
object RuleSubscriptions {
    private const val TAG = "DNSGuard.Subs"
    private const val PREFS = "dnsguard_subscriptions"
    private const val KEY_URLS = "urls"
    private const val KEY_LAST = "last_result"
    // Raised from 30k: the default sources carry ~95k + 12k lines, so the old cap threw
    // away two thirds of the list. 100k is still bounded and measured OK (see VERIFICATION).
    private const val MAX_RULES = 100_000
    private const val KEY_LAST_AT = "last_fetch_at"

    /** Maintained lists that are safe to merge (no playback/CDN domains). */
    val DEFAULT_URLS = listOf(
        "https://anti-ad.net/easylist.txt",
        "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun urls(ctx: Context): List<String> {
        val stored = prefs(ctx).getStringSet(KEY_URLS, null) ?: return DEFAULT_URLS
        return stored.toList().sorted()
    }

    fun setUrls(ctx: Context, list: List<String>) {
        prefs(ctx).edit().putStringSet(KEY_URLS, list.filter { it.startsWith("http") }.toSet()).apply()
    }

    fun lastResult(ctx: Context): String = prefs(ctx).getString(KEY_LAST, "") ?: ""

    fun lastFetchAt(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_AT, 0L)

    private fun markFetched(ctx: Context) {
        prefs(ctx).edit().putLong(KEY_LAST_AT, System.currentTimeMillis()).apply()
    }

    /** True when the list is older than [intervalMs] and there is something to fetch. */
    fun isStale(ctx: Context, intervalMs: Long = DEFAULT_INTERVAL_MS): Boolean =
        urls(ctx).isNotEmpty() && System.currentTimeMillis() - lastFetchAt(ctx) > intervalMs

    /** Daily refresh: ad lists churn, but a daily pull is plenty and keeps writes low. */
    const val DEFAULT_INTERVAL_MS = 24L * 60 * 60 * 1000

    private fun setLastResult(ctx: Context, text: String) {
        prefs(ctx).edit().putString(KEY_LAST, text).apply()
    }

    /** Extract `||domain^` rules from AdGuard/ABP/hosts lists. */
    fun parseRules(text: String): List<String> {
        val out = ArrayList<String>(4096)
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("#") || line.startsWith("[")) continue
            when {
                // AdGuard/ABP domain anchor: ||domain^  (keep only plain domains)
                line.startsWith("||") -> {
                    val body = line.removePrefix("||")
                    val dom = body.substringBefore('^').substringBefore('$').substringBefore('/')
                    if (isPlainDomain(dom)) out.add("||$dom^")
                }
                // hosts format: 0.0.0.0 domain / 127.0.0.1 domain
                line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") -> {
                    val dom = line.substringAfter(' ').trim()
                    if (isPlainDomain(dom)) out.add("||$dom^")
                }
            }
        }
        return out
    }

    private fun isPlainDomain(s: String): Boolean =
        s.length in 4..253 && s.contains('.') &&
            s.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' } &&
            !s.startsWith('.') && !s.endsWith('.')

    private fun download(url: String, timeoutMs: Int = 20_000): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "DNSGuard/1.0")
        }
        try {
            if (conn.responseCode !in 200..299) {
                Log.w(TAG, "http ${conn.responseCode} for $url")
                return null
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrElse {
        Log.w(TAG, "download failed $url: ${it.message}")
        null
    }

    /**
     * Fetch every subscription, merge with [currentRules] and return the new rule text.
     * Never removes existing rules.
     */
    fun fetchAndMerge(ctx: Context, currentRules: String): Pair<String, String> {
        val existing = currentRules.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())

        var totalAdded = 0
        val perSource = StringBuilder()
        for (url in urls(ctx)) {
            val body = download(url)
            if (body == null) {
                perSource.append(url.substringAfter("//").substringBefore('/')).append(":fail ")
                continue
            }
            val parsed = parseRules(body)
            var added = 0
            for (r in parsed) {
                if (existing.size >= MAX_RULES) break
                if (existing.add(r)) added++
            }
            totalAdded += added
            perSource.append(url.substringAfter("//").substringBefore('/')).append(":+$added ")
        }

        val merged = existing.joinToString("\n")
        val summary = "added=$totalAdded total=${existing.size} :: $perSource".trim()
        setLastResult(ctx, summary)
        markFetched(ctx)
        Log.i(TAG, summary)
        return merged to summary
    }
}
