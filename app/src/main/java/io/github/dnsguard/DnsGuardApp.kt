package io.github.dnsguard

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.topjohnwu.superuser.Shell
import io.github.dnsguard.api.AgentApiService
import kotlinx.coroutines.runBlocking

class DnsGuardApp : Application() {

    override fun onCreate() {
        super.onCreate()
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(10),
        )
        // Always bring up the localhost Agent API (token-protected, loopback only) so an
        // Agent can pull live query logs at any time without a manual toggle.
        runBlocking {
            val cfg = AgentApiService.ApiConfig.load(this@DnsGuardApp)
            if (cfg.enabled) AgentApiService.start(this@DnsGuardApp)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_engine),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(R.string.channel_engine_desc) },
        )
    }

    companion object {
        const val CHANNEL_ID = "dnsguard_engine"
    }
}
