package com.notonline.android.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

// 切换桌面图标显示/隐藏（控制 LauncherAlias 启用状态）
object LauncherIconHelper {

    private const val ALIAS_CLASS = "com.notonline.android.LauncherAlias"

    fun isLauncherIconHidden(context: Context): Boolean {
        val cn = ComponentName(context.packageName, ALIAS_CLASS)
        val state = context.packageManager.getComponentEnabledSetting(cn)
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    fun setLauncherIconHidden(context: Context, hidden: Boolean) {
        val cn = ComponentName(context.packageName, ALIAS_CLASS)
        val newState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        context.packageManager.setComponentEnabledSetting(
            cn,
            newState,
            PackageManager.DONT_KILL_APP
        )
    }
}
