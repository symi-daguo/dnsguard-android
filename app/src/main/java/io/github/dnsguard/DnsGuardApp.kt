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
        // Restore the localhost Agent API if the user enabled it previously.
        if (runBlocking { AgentApiService.ApiConfig.load(this@DnsGuardApp).enabled }) {
            AgentApiService.start(this)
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
