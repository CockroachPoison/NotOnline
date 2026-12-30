package com.notonline.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.notonline.android.R
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.data.AppInventoryLoader
import com.notonline.android.data.SettingsStore
import com.notonline.android.i18n.AppStrings
import com.notonline.android.model.FirewallBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

// 快捷磁贴冷启动切换规则时的短时前台服务，避免无后台时被系统回收中断
class FirewallActionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingCount = AtomicInteger(0)

    @Volatile
    private var lastStartId = 0

    @Volatile
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        pendingCount.incrementAndGet()

        val useForeground = intent?.getBooleanExtra(EXTRA_USE_FOREGROUND, true) != false
        if (useForeground) {
            ensureChannel(this)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIF_ID_ACTION, buildNotification(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIF_ID_ACTION, buildNotification(this))
                }
            } catch (e: Throwable) {
                Log.w("NotOnline", "action service startForeground failed: ${e.message}")
            }
        }

        acquireWakeLock()
        val action = intent?.action
        val effectiveNow = intent?.getLongExtra(EXTRA_EFFECTIVE_NOW, -1L)
            ?.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val appContext = applicationContext

        serviceScope.launch {
            try {
                when (action) {
                    ACTION_SCHEDULE_SYNC -> runScheduleSync(appContext, effectiveNow)
                    ACTION_ENABLE -> runToggle(appContext, enable = true)
                    else -> runToggle(appContext, enable = false)
                }
            } finally {
                if (pendingCount.decrementAndGet() <= 0) {
                    releaseWakeLock()
                    try {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                    } catch (_: Throwable) {
                    }
                    stopSelf(lastStartId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        try {
            val existing = wakeLock
            if (existing != null) {
                existing.acquire(30_000L)
                return
            }
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notonline:tile_action").apply {
                setReferenceCounted(false)
                acquire(30_000L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { wl ->
                if (wl.isHeld) wl.release()
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val ACTION_ENABLE = "com.notonline.android.ACTION_TILE_ENABLE"
        const val ACTION_DISABLE = "com.notonline.android.ACTION_TILE_DISABLE"
        const val ACTION_SCHEDULE_SYNC = "com.notonline.android.ACTION_SCHEDULE_SYNC"
        private const val EXTRA_USE_FOREGROUND = "use_foreground"
        private const val EXTRA_EFFECTIVE_NOW = "effective_now"
        private const val CHANNEL_ID = "notonline_vpn_guard"
        private const val NOTIF_ID_ACTION = 2002

        private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun startScheduleSync(
            context: Context,
            effectiveNow: Long = System.currentTimeMillis()
        ): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, FirewallActionService::class.java).apply {
                action = ACTION_SCHEDULE_SYNC
                putExtra(EXTRA_EFFECTIVE_NOW, effectiveNow)
                putExtra(EXTRA_USE_FOREGROUND, true)
            }
            return try {
                appContext.startForegroundService(intent)
                true
            } catch (e: Throwable) {
                Log.w("NotOnline", "startScheduleSync FGS failed: ${e.message}")
                false
            }
        }

        fun startToggle(context: Context, enable: Boolean) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, FirewallActionService::class.java).apply {
                action = if (enable) ACTION_ENABLE else ACTION_DISABLE
                putExtra(EXTRA_USE_FOREGROUND, true)
            }
            try {
                appContext.startForegroundService(intent)
            } catch (e: Throwable) {
                Log.w("NotOnline", "startToggle FGS fallback: ${e.message}")
                val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val wl = try {
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notonline:tile_fallback")?.apply {
                        setReferenceCounted(false)
                        acquire(15_000L)
                    }
                } catch (_: Throwable) {
                    null
                }
                fallbackScope.launch {
                    try {
                        runToggle(appContext, enable)
                    } finally {
                        try {
                            if (wl?.isHeld == true) wl.release()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }

        private suspend fun runScheduleSync(appContext: Context, effectiveNow: Long) {
            val store = SettingsStore.getInstance(appContext)
            try {
                val settings = store.reload()
                Log.i("NotOnline", "schedule sync effectiveNow=$effectiveNow enabled=${settings.firewallEnabled} backend=${settings.backend}")
                if (settings.firewallEnabled) {
                    val groups = AppInventoryLoader.loadUidGroupsForFirewall(
                        appContext,
                        includeRootHidden = (settings.backend == FirewallBackend.ROOT)
                    )
                    FirewallController.applyFirewall(
                        context = appContext,
                        store = store,
                        settings = store.settings.value,
                        groups = groups,
                        nowMillis = effectiveNow
                    )
                    FirewallScheduler.notifyTick(effectiveNow)
                }
            } catch (e: Throwable) {
                Log.w("NotOnline", "schedule sync error: ${e.message}")
            } finally {
                try {
                    FirewallScheduler.syncAlarm(appContext, store.settings.value, afterMillis = effectiveNow)
                } catch (_: Throwable) {
                }
                FirewallController.requestTileRefresh(appContext)
            }
        }

        private suspend fun runToggle(appContext: Context, enable: Boolean) {
            val store = SettingsStore.getInstance(appContext)
            val settings = store.reload()
            try {
                if (enable) {
                    val groups = AppInventoryLoader.loadUidGroupsForFirewall(
                        appContext,
                        includeRootHidden = (settings.backend == FirewallBackend.ROOT)
                    )
                    val res = FirewallController.applyFirewall(
                        appContext,
                        store,
                        store.settings.value,
                        groups
                    )
                    if (res.isFailure) {
                        store.update(commit = true) { it.copy(firewallEnabled = false) }
                        Log.w("NotOnline", "tile enable failed: ${res.exceptionOrNull()?.message}")
                    } else {
                        Log.i("NotOnline", "tile enable ok backend=${settings.backend}")
                    }
                } else {
                    FirewallController.disableFirewall(appContext, store, store.settings.value)
                    Log.i("NotOnline", "tile disable ok backend=${settings.backend}")
                }
            } catch (e: Throwable) {
                if (enable) {
                    store.update(commit = true) { it.copy(firewallEnabled = false) }
                }
                Log.w("NotOnline", "tile toggle error enable=$enable: ${e.message}")
            } finally {
                FirewallController.requestTileRefresh(appContext)
            }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val lang = SettingsStore.getInstance(context).settings.value.language
            val channel = NotificationChannel(
                CHANNEL_ID,
                AppStrings.get(lang, "notif_channel"),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        private fun buildNotification(context: Context): Notification {
            val lang = SettingsStore.getInstance(context).settings.value.language
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_shield)
                .setContentTitle(AppStrings.get(lang, "app_name"))
                .setContentText(AppStrings.get(lang, "tile_notif_applying"))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .build()
        }
    }
}
