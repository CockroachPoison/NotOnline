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

// 开机或应用更新后自动恢复 Root / Shizuku 规则与定时闹钟
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = SettingsStore.getInstance(context)
        val settings = store.reload()
        if (!settings.firewallEnabled) return

        val now = System.currentTimeMillis()
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            if (settings.autoStartOnBoot && settings.backend != FirewallBackend.VPN) {
                if (!FirewallActionService.startScheduleSync(context, now)) {
                    runAsyncFallback(context, store, settings, now)
                }
            } else {
                // 即使未开启开机恢复，也要重新注册定时闹钟，防止重启后闹钟丢失
                FirewallScheduler.syncAlarm(context, settings, afterMillis = now)
            }
            return
        }

        // 应用更新后系统会清空闹钟，无条件重排并在存在定时规则或 VPN 模式下立刻同步
        FirewallScheduler.syncAlarm(context, settings, afterMillis = now)
        if (settings.schedules.any { it.enabled } || settings.backend == FirewallBackend.VPN) {
            if (!FirewallActionService.startScheduleSync(context, now)) {
                runAsyncFallback(context, store, settings, now)
            }
        }
    }

    private fun runAsyncFallback(
        context: Context,
        store: SettingsStore,
        settings: com.notonline.android.model.AppSettings,
        nowMillis: Long
    ) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val groups = AppInventoryLoader.loadUidGroupsForFirewall(
                    context,
                    includeRootHidden = (settings.backend == FirewallBackend.ROOT)
                )
                FirewallController.applyFirewall(context, store, store.settings.value, groups, nowMillis = nowMillis)
            } finally {
                try {
                    FirewallScheduler.syncAlarm(context, store.settings.value, afterMillis = nowMillis)
                } catch (_: Throwable) {
                }
                pending.finish()
            }
        }
    }
}
