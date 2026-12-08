package io.github.dnsguard.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.dnsguard.DnsGuardApp
import io.github.dnsguard.R
import io.github.dnsguard.data.RunMode
import io.github.dnsguard.data.SettingsRepository
import io.github.dnsguard.engine.EngineController
import io.github.dnsguard.root.RootGateway
import io.github.dnsguard.vpn.DnsVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the engine alive. In ROOT mode it also owns the nft redirect rules;
 * in VPN mode it delegates interception to DnsVpnService.
 */
class EngineService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val repo by lazy { SettingsRepository(applicationContext) }

    @Volatile
    private var subsRefreshRunning = false

    @Volatile
    private var backupRunning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        promoteToForeground(getString(R.string.notif_starting))
        scope.launch { boot() }
        return START_STICKY
    }

    private suspend fun boot() {
        val mode = repo.mode.first()
        val port = repo.enginePort.first()
        val serveLan = repo.lanServe.first()
        // One instance per LAN: with serveLan on, bind all interfaces so every device on
        // the network can use this box as its DNS server. Works in VPN mode too (no root
        // needed to serve others; only the local tunnel stays on 127.0.0.1).
        // 5353 is taken by the system mDNS responder, so LAN sharing uses port+1 and keeps
        // the loopback listener for the local tunnel. Two listeners, no port conflict.
        val listen = if (serveLan) listOf("127.0.0.1:$port", "0.0.0.0:${port + 1}")
                     else listOf("127.0.0.1:$port")
        val config = repo.config.first().copy(listen = listen)

        EngineController.setRules(repo.rulesText.first())
        EngineController.setRoutingLists(repo.cnList.first(), repo.gfwList.first())

        val started = EngineController.start(config)
        if (started.isFailure && !EngineController.isRunning()) {
            Log.e(TAG, "engine start failed", started.exceptionOrNull())
            promoteToForeground("启动失败：${started.exceptionOrNull()?.message}")
            return
        }
        // Already-running is fine: we still must make sure the tunnel exists.

        when (mode) {
            RunMode.ROOT -> {
                RootGateway.applyRedirect(port, serveLan = serveLan, redirectLocal = true)
                    .onFailure { Log.e(TAG, "redirect failed", it) }
            }
            RunMode.VPN -> DnsVpnService.start(applicationContext, port)
        }

        promoteToForeground(getString(R.string.notif_running) + " · " + EngineController.listenAddrs().joinToString())
        watchdog(port, mode, serveLan)
    }

    private suspend fun watchdog(port: Int, mode: RunMode, serveLan: Boolean) {
        while (scope.isActive) {
            delay(15_000)
            if (!EngineController.isRunning()) {
                Log.w(TAG, "engine died, restarting")
                // One instance per LAN: with serveLan on, bind all interfaces so every device on
        // the network can use this box as its DNS server. Works in VPN mode too (no root
        // needed to serve others; only the local tunnel stays on 127.0.0.1).
        // 5353 is taken by the system mDNS responder, so LAN sharing uses port+1 and keeps
        // the loopback listener for the local tunnel. Two listeners, no port conflict.
        val listen = if (serveLan) listOf("127.0.0.1:$port", "0.0.0.0:${port + 1}")
                     else listOf("127.0.0.1:$port")
                EngineController.start(repo.config.first().copy(listen = listen))
                if (mode == RunMode.ROOT) {
                    RootGateway.applyRedirect(port, serveLan = serveLan, redirectLocal = true)
                }
            }
            // VPN mode: if the tunnel was revoked (system kill / another VPN took over),
            // the engine keeps resolving but nothing is filtered. Re-establish it.
            if (mode == RunMode.VPN && !DnsVpnService.isAlive()) {
                Log.w(TAG, "vpn tunnel lost, re-establishing")
                DnsVpnService.start(applicationContext, port)
            }
            // Daily configuration backup, bounded to MAX_AUTO_BACKUPS files so storage
            // cannot grow without limit.
            if (!backupRunning && io.github.dnsguard.data.BackupManager.isDue(applicationContext)) {
                backupRunning = true
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val v = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
                        io.github.dnsguard.data.BackupManager
                            .autoBackupIfDue(applicationContext, repo, v)
                    }.onFailure { Log.w(TAG, "auto backup error", it) }
                    backupRunning = false
                }
            }
            // Refresh community lists at most once a day. Runs off the watchdog thread so a
            // slow download never stalls tunnel recovery.
            if (!subsRefreshRunning && io.github.dnsguard.data.RuleSubscriptions.isStale(applicationContext)) {
                subsRefreshRunning = true
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        Log.i(TAG, "refreshing rule subscriptions")
                        val current = repo.rulesText.first()
                        val (merged, summary) = io.github.dnsguard.data.RuleSubscriptions
                            .fetchAndMerge(applicationContext, current)
                        repo.setRules(merged)
                        EngineController.setRules(merged)
                        Log.i(TAG, "subscriptions refreshed: $summary")
                    }.onFailure { Log.w(TAG, "subscription refresh failed", it) }
                    subsRefreshRunning = false
                }
            }
        }
    }

    private fun promoteToForeground(text: String) {
        val notification = NotificationCompat.Builder(this, DnsGuardApp.CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    private fun shutdown() {
        scope.cancel()
        DnsVpnService.stop(applicationContext)
        RootGateway.clearRedirect()
        EngineController.stop()
    }

    /**
     * Swiping the app out of recents must not kill filtering. START_STICKY covers plain
     * process death; this covers the "user removed the task" path, where some OEM builds
     * (MIUI/HyperOS) would otherwise let the tunnel die silently.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "task removed, keeping engine alive")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EngineService"
        private const val NOTIF_ID = 1
        const val ACTION_START = "io.github.dnsguard.action.START"
        const val ACTION_STOP = "io.github.dnsguard.action.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, EngineService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            // stopService is safe from the background; startService(ACTION_STOP) was not.
            context.stopService(Intent(context, EngineService::class.java))
        }
    }
}
