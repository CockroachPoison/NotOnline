package com.notonline.android.service

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.data.AppInventoryLoader
import com.notonline.android.data.SettingsStore
import com.notonline.android.model.FirewallBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// 定时切换闹钟与系统时间/权限变化接收器
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val accepted = action == FirewallScheduler.ACTION_SCHEDULE_TICK ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        if (!accepted) return

        // 精确闹钟权限变更只需快速重排闹钟，避免冷启动扫应用列表导致广播超时 ANR
        if (action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
            val settings = SettingsStore.getInstance(context).reload()
            FirewallScheduler.syncAlarm(context, settings)
            return
        }

        val now = System.currentTimeMillis()
        val targetTime = intent.getLongExtra(FirewallScheduler.EXTRA_TARGET_TIME, -1L)
        val effectiveNow = if (action == FirewallScheduler.ACTION_SCHEDULE_TICK) {
            ScheduleEngine.computeEffectiveTickMillis(now, targetTime)
        } else {
            now
        }

        // 优先提升到前台服务执行，避免冷启动 BroadcastReceiver 被 ColorOS/Doze 冻结
        if (FirewallActionService.startScheduleSync(context, effectiveNow)) {
            Log.i("NotOnline", "schedule tick delegated to FGS action=$action effectiveNow=$effectiveNow")
            return
        }

        val pending = goAsync()
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = try {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notonline:schedule")?.apply {
                setReferenceCounted(false)
                acquire(25_000L)
            }
        } catch (_: Throwable) {
            null
        }

        CoroutineScope(Dispatchers.IO).launch {
            val store = SettingsStore.getInstance(context)
            try {
                val settings = store.reload()
                Log.i("NotOnline", "schedule tick action=$action effectiveNow=$effectiveNow enabled=${settings.firewallEnabled}")
                if (settings.firewallEnabled) {
                    val groups = AppInventoryLoader.loadUidGroupsForFirewall(
                        context,
                        includeRootHidden = (settings.backend == FirewallBackend.ROOT)
                    )
                    FirewallController.applyFirewall(
                        context = context,
                        store = store,
                        settings = store.settings.value,
                        groups = groups,
                        nowMillis = effectiveNow
                    )
                    FirewallScheduler.notifyTick(effectiveNow)
                }
            } catch (e: Throwable) {
                Log.w("NotOnline", "schedule tick error: ${e.message}")
            } finally {
                try {
                    FirewallScheduler.syncAlarm(context, store.settings.value, afterMillis = effectiveNow)
                } catch (_: Throwable) {
                }
                try {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                } catch (_: Throwable) {
                }
                pending.finish()
            }
        }
    }
}
