package com.notonline.android.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.notonline.android.MainActivity
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.data.SettingsStore
import com.notonline.android.i18n.AppStrings
import com.notonline.android.model.AppLanguage
import com.notonline.android.model.FirewallBackend

// 下拉控制中心快捷开关磁贴：点击时立即交给前台服务执行，避免无后台时被系统回收中断
class NotOnlineTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
        val settings = SettingsStore.getInstance(this).settings.value
        if (settings.firewallEnabled && settings.schedules.any { it.enabled }) {
            val now = System.currentTimeMillis()
            FirewallScheduler.syncAlarm(this, settings, afterMillis = now)
            if (settings.lastScheduleSyncMillis > 0L &&
                ScheduleEngine.hasBoundaryBetween(settings.schedules, settings.lastScheduleSyncMillis, now)
            ) {
                FirewallActionService.startScheduleSync(this, now)
            }
        }
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { handleTileClick() }
            return
        }
        handleTileClick()
    }

    private fun handleTileClick() {
        val store = SettingsStore.getInstance(this)
        val settings = store.reload()
        val currentlyActive = FirewallController.isEffectivelyActive(settings)
        Log.i("NotOnline", "tile click currentlyActive=$currentlyActive backend=${settings.backend}")

        if (currentlyActive) {
            store.update(commit = true) { it.copy(firewallEnabled = false) }
            updateTileState(active = false, language = settings.language)
            if (settings.backend == FirewallBackend.VPN && settings.appliedShizukuPackages.isEmpty()) {
                BlackholeVpnService.stop(this)
                FirewallScheduler.cancel(this)
                FirewallController.notifyVpnStopped(this)
            } else {
                FirewallActionService.startToggle(this, enable = false)
            }
            return
        }

        if (settings.backend == FirewallBackend.VPN) {
            if (VpnService.prepare(this) != null) {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(MainActivity.EXTRA_REQUEST_VPN, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        2002,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
                return
            }
            store.update(commit = true) { it.copy(firewallEnabled = true) }
            updateTileState(active = true, language = settings.language)
            BlackholeVpnService.startRefresh(this)
            return
        }

        store.update(commit = true) { it.copy(firewallEnabled = true) }
        updateTileState(active = true, language = settings.language)
        FirewallActionService.startToggle(this, enable = true)
    }

    private fun refreshTile() {
        val store = SettingsStore.getInstance(this)
        val settings = store.reload()
        updateTileState(
            active = FirewallController.isEffectivelyActive(settings),
            language = settings.language
        )
    }

    private fun updateTileState(active: Boolean, language: AppLanguage) {
        val tile = qsTile ?: return
        tile.label = AppStrings.get(language, "app_name")
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
