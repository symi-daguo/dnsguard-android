package io.github.dnsguard.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backup / restore of everything a user configured, so a reinstall, a device swap or a
 * bad edit never costs them their setup.
 *
 * Storage discipline (hard product requirements):
 * - automatic backups live in the app's private dir, at most [MAX_AUTO_BACKUPS] files;
 * - a backup is written only once per [AUTO_INTERVAL_MS] (checked on the engine watchdog),
 *   so the flash is not rewritten on every launch;
 * - writes go to a temp file then rename, so an interrupted write cannot leave a
 *   half-written backup behind.
 */
object BackupManager {
    private const val TAG = "DNSGuard.Backup"
    private const val DIR = "backups"
    private const val PREFIX = "dnsguard-backup-"
    const val MAX_AUTO_BACKUPS = 3
    const val AUTO_INTERVAL_MS = 24L * 60 * 60 * 1000L
    private const val KEY_LAST_AUTO = "last_auto_backup_at"

    private fun dir(ctx: Context): File = File(ctx.filesDir, DIR).apply { mkdirs() }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("dnsguard_backup", Context.MODE_PRIVATE)

    fun lastAutoBackupAt(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_AUTO, 0L)

    fun isDue(ctx: Context): Boolean =
        System.currentTimeMillis() - lastAutoBackupAt(ctx) > AUTO_INTERVAL_MS

    /** Serialises the current configuration. Shared by the API and the auto-backup job. */
    suspend fun snapshot(ctx: Context, repo: SettingsRepository, appVersion: String): JSONObject {
        val cfg = repo.config.first()
        return JSONObject().apply {
            put("format", "dnsguard-backup")
            put("formatVersion", 1)
            put("appVersion", appVersion)
            put("createdAt", System.currentTimeMillis())
            put("rules", repo.rulesText.first())
            put("cnList", repo.cnList.first())
            put("gfwList", repo.gfwList.first())
            put("config", EngineConfigCodec.toJson(cfg))
            put("mode", repo.mode.first().name)
            put("port", repo.enginePort.first())
            put("autostart", repo.autostart.first())
            put("lanServe", repo.lanServe.first())
            put("subscriptions", org.json.JSONArray(RuleSubscriptions.urls(ctx)))
        }
    }

    /** Applies a backup object. Returns the list of applied keys for the API response. */
    suspend fun restore(ctx: Context, repo: SettingsRepository, o: JSONObject): List<String> {
        val applied = ArrayList<String>()
        o.optString("rules").takeIf { it.isNotBlank() }?.let {
            repo.setRules(it); applied += "rules"
        }
        o.optString("cnList").takeIf { it.isNotBlank() }?.let { repo.setCnList(it); applied += "cnList" }
        o.optString("gfwList").takeIf { it.isNotBlank() }?.let { repo.setGfwList(it); applied += "gfwList" }
        o.optJSONObject("config")?.let {
            repo.setConfig(EngineConfigCodec.fromJson(it)); applied += "config"
        }
        o.optString("mode").takeIf { it.isNotBlank() }?.let {
            runCatching { RunMode.valueOf(it) }.getOrNull()?.let { m -> repo.setMode(m); applied += "mode" }
        }
        if (o.has("port")) { repo.setEnginePort(o.optInt("port", 5353)); applied += "port" }
        if (o.has("autostart")) { repo.setAutostart(o.optBoolean("autostart")); applied += "autostart" }
        if (o.has("lanServe")) { repo.setLanServe(o.optBoolean("lanServe")); applied += "lanServe" }
        o.optJSONArray("subscriptions")?.let { arr ->
            val urls = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { u -> u.isNotBlank() } }
            if (urls.isNotEmpty()) { RuleSubscriptions.setUrls(ctx, urls); applied += "subscriptions" }
        }
        // Push rules and routing into the running engine so the restore takes effect at once.
        EngineControllerBridge.applyAfterRestore(ctx, repo)
        return applied
    }

    /**
     * Writes an automatic backup if one is due, then prunes older files.
     * Returns the created file, or null when nothing was due.
     */
    suspend fun autoBackupIfDue(ctx: Context, repo: SettingsRepository, appVersion: String): File? {
        if (!isDue(ctx)) return null
        return runCatching {
            val json = snapshot(ctx, repo, appVersion).toString()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val target = File(dir(ctx), "$PREFIX$stamp.json")
            val tmp = File(dir(ctx), "$PREFIX$stamp.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IllegalStateException("rename failed")
            }
            prune(ctx)
            prefs(ctx).edit().putLong(KEY_LAST_AUTO, System.currentTimeMillis()).apply()
            Log.i(TAG, "auto backup written: ${target.name} (${json.length} bytes)")
            target
        }.getOrElse {
            Log.w(TAG, "auto backup failed: ${it.message}")
            null
        }
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name } ?: emptyList()

    /** Keeps only the newest [MAX_AUTO_BACKUPS]; anything else is deleted. */
    fun prune(ctx: Context) {
        list(ctx).drop(MAX_AUTO_BACKUPS).forEach { runCatching { it.delete() } }
    }
}

internal object EngineControllerBridge {
    /**
     * Re-applies the restored configuration to the running engine.
     *
     * Rules alone are not enough: a restore can flip `lanServe`, which changes the listener
     * set. Restarting with the restored (stale) config silently dropped the LAN listener
     * (observed: lanServe=true but listen=[127.0.0.1:5353] only).
     */
    suspend fun applyAfterRestore(ctx: Context, repo: SettingsRepository) {
        runCatching {
            val port = repo.enginePort.first()
            val serveLan = repo.lanServe.first()
            val listen = if (serveLan) listOf("127.0.0.1:$port", "0.0.0.0:${port + 1}")
                         else listOf("127.0.0.1:$port")
            val cfg = repo.config.first().copy(listen = listen)
            repo.setConfig(cfg)

            val rules = repo.rulesText.first()
            val cn = repo.cnList.first()
            val gfw = repo.gfwList.first()

            val ec = io.github.dnsguard.engine.EngineController
            if (ec.isRunning()) {
                // Restart so the listener set matches the restored settings.
                ec.start(cfg)
            }
            ec.setRules(rules)
            if (cn.isNotBlank() || gfw.isNotBlank()) ec.setRoutingLists(cn, gfw)
            Log.i("DNSGuard.Backup", "restore applied: listen=$listen")
        }
    }
}

/** JSON <-> EngineConfig, kept in one place so backup and API agree. */
object EngineConfigCodec {
    fun toJson(cfg: io.github.dnsguard.data.EngineConfig): JSONObject = JSONObject().apply {
        put("listen", org.json.JSONArray(cfg.listen))
        put("cnUpstreams", org.json.JSONArray(cfg.cnUpstreams))
        put("gfwUpstreams", org.json.JSONArray(cfg.gfwUpstreams))
        put("defaultUpstreams", org.json.JSONArray(cfg.defaultUpstreams))
        put("fallbacks", org.json.JSONArray(cfg.fallbacks))
        put("bootstrap", org.json.JSONArray(cfg.bootstrap))
        put("cacheEnabled", cfg.cacheEnabled)
        put("cacheSizeBytes", cfg.cacheSizeBytes)
        put("cacheMinTTL", cfg.cacheMinTTL)
        put("cacheMaxTTL", cfg.cacheMaxTTL)
        put("blockMode", cfg.blockMode)
        put("dnssec", cfg.dnssec)
        put("enableEdns", cfg.enableEdns)
        put("maxGoroutines", cfg.maxGoroutines)
        put("upstreamMode", cfg.upstreamMode)
        put("timeoutSeconds", cfg.timeoutSeconds)
        put("ringCapacity", cfg.ringCapacity)
    }

    fun fromJson(o: JSONObject): EngineConfig {
        val base = EngineConfig()
        fun arr(k: String, d: List<String>): List<String> =
            o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: d
        return EngineConfig(
            listen = arr("listen", base.listen),
            cnUpstreams = arr("cnUpstreams", base.cnUpstreams),
            gfwUpstreams = arr("gfwUpstreams", base.gfwUpstreams),
            defaultUpstreams = arr("defaultUpstreams", base.defaultUpstreams),
            fallbacks = arr("fallbacks", base.fallbacks),
            bootstrap = arr("bootstrap", base.bootstrap),
            cacheEnabled = o.optBoolean("cacheEnabled", base.cacheEnabled),
            cacheSizeBytes = o.optInt("cacheSizeBytes", base.cacheSizeBytes),
            cacheMinTTL = o.optInt("cacheMinTTL", base.cacheMinTTL),
            cacheMaxTTL = o.optInt("cacheMaxTTL", base.cacheMaxTTL),
            blockMode = o.optString("blockMode", base.blockMode),
            dnssec = o.optBoolean("dnssec", base.dnssec),
            enableEdns = o.optBoolean("enableEdns", base.enableEdns),
            maxGoroutines = o.optInt("maxGoroutines", base.maxGoroutines),
            upstreamMode = o.optString("upstreamMode", base.upstreamMode),
            timeoutSeconds = o.optInt("timeoutSeconds", base.timeoutSeconds),
            ringCapacity = o.optInt("ringCapacity", base.ringCapacity),
        )
    }
}
