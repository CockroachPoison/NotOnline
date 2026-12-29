package com.notonline.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.notonline.android.MainActivity
import com.notonline.android.R
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallPolicy
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.data.AppInventoryLoader
import com.notonline.android.data.SettingsStore
import com.notonline.android.i18n.AppStrings
import com.notonline.android.model.FirewallBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
            val initText = if (cachedPkgs.isEmpty()) {
                AppStrings.get(settings.language, "vpn_notif_empty")
            } else {
                AppStrings.format(settings.language, "vpn_notif_active", cachedPkgs.size)
            }
            startForeground(NOTIFICATION_ID, buildNotification(initText))
            if (cachedPkgs.isNotEmpty()) {
                establishBlackhole(cachedPkgs.toList())
                FirewallController.notifyVpnStarted(this, cachedPkgs.size)
            }
            serviceScope.launch {
                val groups = AppInventoryLoader.loadUidGroupsForFirewall(this@BlackholeVpnService, includeRootHidden = false)
                val latest = store.reload()
                val computed = FirewallPolicy.collectBlockedPackages(groups, latest)
                store.update(commit = true) { it.copy(lastVpnBlockedPackages = computed) }
                if (computed.isEmpty()) {
                    stopVpn()
                    FirewallController.notifyVpnStopped(this@BlackholeVpnService)
                } else if (computed != cachedPkgs) {
                    establishBlackhole(computed.toList())
                    FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
                }
                FirewallScheduler.syncAlarm(this@BlackholeVpnService, store.settings.value)
                FirewallController.requestTileRefresh(this@BlackholeVpnService)
            }
            return START_STICKY
        }

        if (action == ACTION_START) {
            val pkgs = intent.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES).orEmpty()
            store.update { it.copy(lastVpnBlockedPackages = pkgs.toSet()) }
            val text = if (pkgs.isEmpty()) {
                AppStrings.get(settings.language, "vpn_notif_empty")
            } else {
                AppStrings.format(settings.language, "vpn_notif_active", pkgs.size)
            }
            startForeground(NOTIFICATION_ID, buildNotification(text))
            if (pkgs.isEmpty()) {
                stopVpn()
                FirewallController.notifyVpnStopped(this)
            } else {
                establishBlackhole(pkgs)
                FirewallController.notifyVpnStarted(this, pkgs.size)
            }
            return START_STICKY
        }

        // 处理夜间被杀后台后的 START_STICKY 自动重建，或系统「始终开启的 VPN」拉起
        val isAlwaysOn = action == SERVICE_INTERFACE
        if (!isAlwaysOn && (!settings.firewallEnabled || settings.backend != FirewallBackend.VPN)) {
            // 先调用 startForeground 再退出，避免 Android 12+ 报未及时启动前台异常
            startForeground(NOTIFICATION_ID, buildNotification(AppStrings.get(settings.language, "vpn_notif_empty")))
            stopNow()
            return START_NOT_STICKY
        }

        if (isAlwaysOn) {
            store.update { it.copy(firewallEnabled = true, backend = FirewallBackend.VPN) }
        }
        val cachedPkgs = settings.lastVpnBlockedPackages
        val initText = if (cachedPkgs.isEmpty()) {
            AppStrings.get(settings.language, "vpn_notif_empty")
        } else {
            AppStrings.format(settings.language, "vpn_notif_active", cachedPkgs.size)
        }
        startForeground(NOTIFICATION_ID, buildNotification(initText))
        if (cachedPkgs.isNotEmpty()) {
            establishBlackhole(cachedPkgs.toList())
            FirewallController.notifyVpnStarted(this, cachedPkgs.size)
        } else {
            serviceScope.launch {
                val groups = AppInventoryLoader.loadUidGroups(this@BlackholeVpnService, settings.language)
                val computed = FirewallPolicy.collectBlockedPackages(groups, store.settings.value)
                store.update { it.copy(lastVpnBlockedPackages = computed) }
                if (computed.isNotEmpty()) {
                    establishBlackhole(computed.toList())
                    FirewallController.notifyVpnStarted(this@BlackholeVpnService, computed.size)
                }
            }
        }
        return START_STICKY
    }

    private fun stopNow() {
        stopVpn()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun establishBlackhole(blockedPackages: List<String>) {
        stopVpn()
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
            _isRunning.value = false
            return
        }

        val pfd = try {
            builder.establish()
        } catch (_: Throwable) {
            null
        } ?: return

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
