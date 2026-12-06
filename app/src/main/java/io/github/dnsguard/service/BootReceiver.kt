package io.github.dnsguard.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.dnsguard.data.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val autostart = runBlocking { SettingsRepository(context).autostart.first() }
        if (autostart) EngineService.start(context)
    }
}
