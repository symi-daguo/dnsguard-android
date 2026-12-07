package io.github.dnsguard.accessibility

import android.content.Context

/** Stores which apps the splash-skip service is allowed to touch. Local-only. */
object Scopes {
    private const val PREFS = "dnsguard_splash_scopes"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PACKAGES = "packages"

    // Narrow defaults: only the video apps the user is targeting.
    private val DEFAULT_PACKAGES = setOf(
        "com.youku.phone",
        "com.qqlive",           // 腾讯视频
        "com.qiyi.video",       // 爱奇艺
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, value: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun packages(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_PACKAGES, DEFAULT_PACKAGES) ?: DEFAULT_PACKAGES

    fun setPackages(ctx: Context, value: Set<String>) {
        prefs(ctx).edit().putStringSet(KEY_PACKAGES, value).apply()
    }

    fun isEnabled(ctx: Context, pkg: String): Boolean = isEnabled(ctx) && pkg in packages(ctx)
}
