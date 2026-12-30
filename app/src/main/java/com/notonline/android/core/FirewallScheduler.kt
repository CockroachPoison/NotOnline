package com.notonline.android.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.notonline.android.model.AppSettings
import com.notonline.android.service.ScheduleReceiver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 使用 AlarmManager 注册下一次定时规则切换点
object FirewallScheduler {

    const val ACTION_SCHEDULE_TICK = "com.notonline.android.ACTION_SCHEDULE_TICK"
    const val EXTRA_TARGET_TIME = "target_time"
    private const val REQUEST_CODE = 3001

    private val _lastTickMillis = MutableStateFlow(System.currentTimeMillis())
    val lastTickMillis: StateFlow<Long> = _lastTickMillis.asStateFlow()

    fun notifyTick(nowMillis: Long = System.currentTimeMillis()) {
        _lastTickMillis.value = nowMillis
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return am.canScheduleExactAlarms()
    }

    fun syncAlarm(
        context: Context,
        settings: AppSettings,
        afterMillis: Long = System.currentTimeMillis()
    ): Long? {
        if (!settings.firewallEnabled) {
            cancel(context)
            return null
        }
        val next = ScheduleEngine.findNextBoundaryMillis(settings.schedules, afterMillis)
        if (next == null) {
            cancel(context)
            return null
        }
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        val intent = Intent(context, ScheduleReceiver::class.java).apply {
            action = ACTION_SCHEDULE_TICK
            putExtra(EXTRA_TARGET_TIME, next)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        var usedExact = false
        if (canScheduleExactAlarms(context)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
                usedExact = true
            } catch (_: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
        Log.i("NotOnline", "schedule alarm at=$next exact=$usedExact afterMillis=$afterMillis")
        return next
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ScheduleReceiver::class.java).apply {
            action = ACTION_SCHEDULE_TICK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        am.cancel(pi)
        pi.cancel()
    }
}
