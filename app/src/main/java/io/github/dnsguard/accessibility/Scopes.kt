package io.github.dnsguard.accessibility

import android.content.Context

/** Stores which apps the splash-skip service is allowed to touch. Local-only. */
object Scopes {
    private const val PREFS = "dnsguard_splash_scopes"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PACKAGES = "packages"

    // Video apps only. TV builds use different package names than the phone builds —
    // that mismatch is why splash-skip never fired on the TV box before.
    private val DEFAULT_PACKAGES = setOf(
        // phone
        "com.tencent.qqlive",   // 腾讯视频
        "com.qiyi.video",       // 爱奇艺
        "com.youku.phone",      // 优酷
        // TV / box
        "com.ktcp.video",       // 云视听极光（腾讯视频 TV）
        "com.gitvdemo.video",   // 银河奇异果（爱奇艺 TV）
        "com.togic.livevideo",  // 优酷 TV（部分机型）
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Accessibility events fire dozens of times per second during playback; reading
    // SharedPreferences and rebuilding the set on every event caused needless wakeups.
    @Volatile private var cachedEnabled: Boolean? = null
    @Volatile private var cachedPackages: Set<String>? = null

    // Default on: the OS-level grant is the real permission. Requiring a second in-app
    // switch meant the service connected but silently did nothing (observed on TV).
    fun isEnabled(ctx: Context): Boolean =
        cachedEnabled ?: prefs(ctx).getBoolean(KEY_ENABLED, true).also { cachedEnabled = it }

    fun setEnabled(ctx: Context, value: Boolean) {
        cachedEnabled = value
        prefs(ctx).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun packages(ctx: Context): Set<String> {
        cachedPackages?.let { return it }
        // Union with defaults so previously stored lists still pick up TV package names.
        val stored = prefs(ctx).getStringSet(KEY_PACKAGES, null)?.toSet().orEmpty()
        val result = if (stored.isEmpty()) DEFAULT_PACKAGES else stored + DEFAULT_PACKAGES
        cachedPackages = result
        return result
    }

    fun setPackages(ctx: Context, value: Set<String>) {
        cachedPackages = value + DEFAULT_PACKAGES
        prefs(ctx).edit().putStringSet(KEY_PACKAGES, value).apply()
    }

    fun isEnabled(ctx: Context, pkg: String): Boolean = isEnabled(ctx) && pkg in packages(ctx)
}
