package com.notonline.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import com.notonline.android.MainActivity
import com.notonline.android.R
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallPolicy
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.data.AppInventoryLoader
import com.notonline.android.data.SettingsStore
import com.notonline.android.i18n.AppStrings
import com.notonline.android.model.AppLanguage
import com.notonline.android.model.FirewallBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FileInputStream

// 免 Root 本地 VPN 黑洞：仅将禁用联网的应用导入空隧道并丢弃数据包
class BlackholeVpnService : VpnService() {

    @Volatile
    private var tunInterface: ParcelFileDescriptor? = null
    private var drainThread: Thread? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scheduleLoopJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val store = SettingsStore.getInstance(this)
        val settings = store.reload()
        val action = intent?.action

        if (action == ACTION_STOP) {
            FirewallScheduler.cancel(this)
            stopNow()
            store.update(commit = true) { it.copy(firewallEnabled = false) }
            FirewallController.notifyVpnStopped(this)
            return START_NOT_STICKY
        }

        if (action == ACTION_START_REFRESH) {
            val cachedPkgs = settings.lastVpnBlockedPackages
            startForegroundCompat(buildNotificationForCount(settings.language, cachedPkgs.size))
            if (cachedPkgs.isNotEmpty()) {
                if (establishBlackhole(cachedPkgs.toList())) {
                    FirewallController.notifyVpnStarted(this, cachedPkgs.size)
                } else {
                    FirewallController.notifyVpnStopped(this)
                }
            }
            serviceScope.launch {
                val now = System.currentTimeMillis()
                val groups = AppInventoryLoader.loadUidGroupsForFirewall(this@BlackholeVpnService, includeRootHidden = false)
                val latest = store.reload()
                val computed = FirewallPolicy.collectBlockedPackages(groups, latest, now)
                store.update(commit = true) {
                    it.copy(lastVpnBlockedPackages = computed, lastScheduleSyncMillis = now)
                }
                if (computed.isEmpty()) {
                    stopVpn()
                    updateNotification(latest.language, 0)
                    FirewallController.notifyVpnStarted(this@BlackholeVpnService, 0)
                } else if (computed != cachedPkgs || !_isRunning.value) {
                    if (establishBlackhole(computed.toList())) {
                        updateNotification(latest.language, computed.size)
                        FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
                    } else {
                        FirewallController.notifyVpnStopped(this@BlackholeVpnService)
                    }
                } else {
                    updateNotification(latest.language, computed.size)
                    FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
                }
                FirewallScheduler.syncAlarm(this@BlackholeVpnService, store.settings.value, afterMillis = now)
                FirewallController.requestTileRefresh(this@BlackholeVpnService)
                armInternalScheduleLoop()
            }
            return START_STICKY
        }

        if (action == ACTION_START) {
            val pkgs = intent.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES).orEmpty()
            store.update(commit = true) { it.copy(lastVpnBlockedPackages = pkgs.toSet()) }
            startForegroundCompat(buildNotificationForCount(settings.language, pkgs.size))
            if (pkgs.isEmpty()) {
                stopVpn()
                updateNotification(settings.language, 0)
                FirewallController.notifyVpnStarted(this, 0)
            } else {
                if (establishBlackhole(pkgs)) {
                    updateNotification(settings.language, pkgs.size)
                    FirewallController.notifyVpnStarted(this, pkgs.size)
                } else {
                    FirewallController.notifyVpnStopped(this)
                }
            }
            armInternalScheduleLoop()
            return START_STICKY
        }

        // 处理夜间被杀后台后的 START_STICKY 自动重建，或系统「始终开启的 VPN」拉起
        val isAlwaysOn = action == SERVICE_INTERFACE
        if (!isAlwaysOn && (!settings.firewallEnabled || settings.backend != FirewallBackend.VPN)) {
            // 先调用 startForeground 再退出，避免 Android 12+ 报未及时启动前台异常
            startForegroundCompat(buildNotificationForCount(settings.language, 0))
            stopNow()
            return START_NOT_STICKY
        }

        if (isAlwaysOn) {
            store.update { it.copy(firewallEnabled = true, backend = FirewallBackend.VPN) }
        }
        val cachedPkgs = settings.lastVpnBlockedPackages
        startForegroundCompat(buildNotificationForCount(settings.language, cachedPkgs.size))
        if (cachedPkgs.isNotEmpty()) {
            if (establishBlackhole(cachedPkgs.toList())) {
                FirewallController.notifyVpnStarted(this, cachedPkgs.size)
            } else {
                FirewallController.notifyVpnStopped(this)
            }
        }
        // 即使已有缓存也重新按当前时间评估定时规则并重排闹钟
        serviceScope.launch {
            val now = System.currentTimeMillis()
            val groups = AppInventoryLoader.loadUidGroupsForFirewall(this@BlackholeVpnService, includeRootHidden = false)
            val latest = store.reload()
            val computed = FirewallPolicy.collectBlockedPackages(groups, latest, now)
            store.update(commit = true) {
                it.copy(lastVpnBlockedPackages = computed, lastScheduleSyncMillis = now)
            }
            if (computed.isEmpty()) {
                stopVpn()
                updateNotification(latest.language, 0)
                FirewallController.notifyVpnStarted(this@BlackholeVpnService, 0)
            } else if (computed != cachedPkgs || !_isRunning.value) {
                if (establishBlackhole(computed.toList())) {
                    updateNotification(latest.language, computed.size)
                    FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
                } else {
                    FirewallController.notifyVpnStopped(this@BlackholeVpnService)
                }
            } else {
                updateNotification(latest.language, computed.size)
                FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
            }
            FirewallScheduler.syncAlarm(this@BlackholeVpnService, store.settings.value, afterMillis = now)
            FirewallController.requestTileRefresh(this@BlackholeVpnService)
            armInternalScheduleLoop()
        }
        return START_STICKY
    }

    // VPN 服务本身处于前台运行态时，内部协程直接按边界切换规则，不依赖容易被延迟的 AlarmManager
    private fun armInternalScheduleLoop() {
        scheduleLoopJob?.cancel()
        scheduleLoopJob = serviceScope.launch {
            val store = SettingsStore.getInstance(this@BlackholeVpnService)
            while (isActive) {
                val cur = store.reload()
                if (!cur.firewallEnabled || cur.backend != FirewallBackend.VPN) break
                val now = System.currentTimeMillis()
                val next = ScheduleEngine.findNextBoundaryMillis(cur.schedules, now) ?: break
                val waitMs = (next - now + 1_000L).coerceAtLeast(1_000L)
                delay(waitMs)
                val latest = store.reload()
                if (!latest.firewallEnabled || latest.backend != FirewallBackend.VPN) break
                val evalNow = maxOf(System.currentTimeMillis(), next + 1_000L)
                val groups = AppInventoryLoader.loadUidGroupsForFirewall(this@BlackholeVpnService, includeRootHidden = false)
                val computed = FirewallPolicy.collectBlockedPackages(groups, latest, evalNow)
                val prev = latest.lastVpnBlockedPackages
                store.update(commit = true) {
                    it.copy(lastVpnBlockedPackages = computed, lastScheduleSyncMillis = evalNow)
                }
                if (computed.isEmpty()) {
                    stopVpn()
                    updateNotification(latest.language, 0)
                    FirewallController.notifyVpnStarted(this@BlackholeVpnService, 0)
                } else if (computed != prev || !_isRunning.value) {
                    if (establishBlackhole(computed.toList())) {
                        updateNotification(latest.language, computed.size)
                        FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
                    } else {
                        FirewallController.notifyVpnStopped(this@BlackholeVpnService)
                    }
                } else {
                    updateNotification(latest.language, computed.size)
                }
                FirewallScheduler.notifyTick(evalNow)
                FirewallScheduler.syncAlarm(this@BlackholeVpnService, store.settings.value, afterMillis = evalNow)
                FirewallController.requestTileRefresh(this@BlackholeVpnService)
            }
        }
    }

    private fun stopNow() {
        scheduleLoopJob?.cancel()
        scheduleLoopJob = null
        stopVpn()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun establishBlackhole(blockedPackages: List<String>): Boolean {
        val builder = Builder()
            .setSession("NotOnline")
            .addAddress("10.215.173.1", 32)
            .addAddress("fd00:1:fd00:1::1", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer("10.215.173.2")
            .setBlocking(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        val selfPkg = packageName
        var addedCount = 0
        for (pkg in blockedPackages) {
            if (pkg == selfPkg) continue
            try {
                builder.addAllowedApplication(pkg)
                addedCount++
            } catch (_: PackageManager.NameNotFoundException) {
            } catch (_: Throwable) {
            }
        }

        // 若没有可导入的包名，绝不能建立全局空路由，以免误断全机网络
        if (addedCount == 0) {
            stopVpn()
            Log.i("NotOnline", "vpn establish skipped: requested=${blockedPackages.size} added=0")
            return false
        }

        // 先建立新隧道再关闭旧隧道，避免定时切换瞬间出现无保护空窗
        val oldThread = drainThread
        val oldPfd = tunInterface
        val pfd = try {
            builder.establish()
        } catch (e: Throwable) {
            Log.w("NotOnline", "vpn establish error: ${e.message}")
            null
        }
        if (pfd == null) {
            stopVpn()
            Log.w("NotOnline", "vpn establish failed: requested=${blockedPackages.size} added=$addedCount")
            return false
        }

        tunInterface = pfd
        _isRunning.value = true

        val thread = Thread({
            val buffer = ByteArray(16384)
            try {
                FileInputStream(pfd.fileDescriptor).use { input ->
                    while (!Thread.currentThread().isInterrupted) {
                        val n = input.read(buffer)
                        if (n < 0) break
                    }
                }
            } catch (_: Throwable) {
            }
        }, "notonline-vpn-drain")
        thread.isDaemon = true
        drainThread = thread
        thread.start()

        oldThread?.interrupt()
        try {
            oldPfd?.close()
        } catch (_: Throwable) {
        }
        Log.i("NotOnline", "vpn establish ok: requested=${blockedPackages.size} added=$addedCount")
        return true
    }

    private fun stopVpn() {
        _isRunning.value = false
        val t = drainThread
        drainThread = null
        t?.interrupt()
        val pfd = tunInterface
        tunInterface = null
        try {
            pfd?.close()
        } catch (_: Throwable) {
        }
    }

    override fun onRevoke() {
        FirewallScheduler.cancel(this)
        stopNow()
        SettingsStore.getInstance(this).update(commit = true) { it.copy(firewallEnabled = false) }
        FirewallController.notifyVpnStopped(this)
        super.onRevoke()
    }

    override fun onDestroy() {
        scheduleLoopJob?.cancel()
        scheduleLoopJob = null
        stopVpn()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val lang = SettingsStore.getInstance(this).settings.value.language
        val channel = NotificationChannel(
            CHANNEL_ID,
            AppStrings.get(lang, "notif_channel"),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotificationForCount(language: AppLanguage, count: Int): Notification {
        val text = if (count <= 0) {
            AppStrings.get(language, "vpn_notif_empty")
        } else {
            AppStrings.format(language, "vpn_notif_active", count)
        }
        return buildNotification(text)
    }

    private fun updateNotification(language: AppLanguage, count: Int) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotificationForCount(language, count))
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(text: String): Notification {
        val lang = SettingsStore.getInstance(this).settings.value.language
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, BlackholeVpnService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_shield)
            .setContentTitle(AppStrings.get(lang, "app_name"))
            .setContentText(text)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, AppStrings.get(lang, "btn_stop"), stopPi)
            .build()
    }

    companion object {
        const val ACTION_START = "com.notonline.android.VPN_START"
        const val ACTION_START_REFRESH = "com.notonline.android.VPN_START_REFRESH"
        const val ACTION_STOP = "com.notonline.android.VPN_STOP"
        const val EXTRA_BLOCKED_PACKAGES = "blocked_packages"

        private const val CHANNEL_ID = "notonline_vpn_guard"
        private const val NOTIFICATION_ID = 2001

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        @Volatile
        private var activeInstance: BlackholeVpnService? = null

        fun start(context: Context, blockedPackages: Collection<String>) {
            val intent = Intent(context, BlackholeVpnService::class.java).apply {
                action = ACTION_START
                putStringArrayListExtra(EXTRA_BLOCKED_PACKAGES, ArrayList(blockedPackages))
            }
            context.startForegroundService(intent)
        }

        fun startRefresh(context: Context) {
            val intent = Intent(context, BlackholeVpnService::class.java).apply {
                action = ACTION_START_REFRESH
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            // 直接调用当前实例停止并调用 stopService，避免后台 startService 被系统限制
            activeInstance?.stopNow()
            _isRunning.value = false
            try {
                context.stopService(Intent(context, BlackholeVpnService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
