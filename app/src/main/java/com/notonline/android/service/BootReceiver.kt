package com.notonline.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.data.AppInventoryLoader
import com.notonline.android.data.SettingsStore
import com.notonline.android.model.FirewallBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// 开机完成后自动恢复 Root / Shizuku 拦截规则
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val store = SettingsStore.getInstance(context)
        val settings = store.reload()
        if (!settings.firewallEnabled || !settings.autoStartOnBoot) return
        if (settings.backend == FirewallBackend.VPN) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val groups = AppInventoryLoader.loadUidGroupsForFirewall(
                    context,
                    includeRootHidden = (settings.backend == FirewallBackend.ROOT)
                )
                FirewallController.applyFirewall(context, store, store.settings.value, groups)
            } finally {
                try {
                    FirewallScheduler.syncAlarm(context, store.settings.value)
                } catch (_: Throwable) {
                }
                pending.finish()
            }
        }
    }
}
