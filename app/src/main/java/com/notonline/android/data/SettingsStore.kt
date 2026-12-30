package com.notonline.android.data

import android.content.Context
import android.content.SharedPreferences
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.model.AccentOption
import com.notonline.android.model.AppLanguage
import com.notonline.android.model.AppSettings
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.ThemeColorMode
import com.notonline.android.model.UiStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 本地设置存储（SharedPreferences）
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun reload(): AppSettings {
        val fresh = read()
        _settings.value = fresh
        return fresh
    }

    private fun read(): AppSettings {
        val backend = enumOrDefault(prefs.getString(KEY_BACKEND, null), FirewallBackend.ROOT)
        val uiStyle = enumOrDefault(prefs.getString(KEY_UI_STYLE, null), UiStyle.MIUIX)
        val colorMode = enumOrDefault(prefs.getString(KEY_COLOR_MODE, null), ThemeColorMode.SYSTEM)
        val language = enumOrDefault(prefs.getString(KEY_LANGUAGE, null), AppLanguage.SYSTEM)

        return AppSettings(
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
            backend = backend,
            firewallEnabled = prefs.getBoolean(KEY_FIREWALL_ENABLED, false),
            protectCriticalSystem = prefs.getBoolean(KEY_PROTECT_CRITICAL, true),
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_BOOT, false),
            onlyInternetApps = prefs.getBoolean(KEY_ONLY_INTERNET, true),
            allowedSystemKeys = prefs.getStringSet(KEY_ALLOWED_SYS, null)?.toSet().orEmpty(),
            forceBlockedSystemKeys = prefs.getStringSet(KEY_FORCE_BLOCK_SYS, null)?.toSet().orEmpty(),
            blockedUserKeys = prefs.getStringSet(KEY_BLOCKED_USER, null)?.toSet().orEmpty(),
            appliedShizukuPackages = prefs.getStringSet(KEY_APPLIED_SHIZUKU, null)?.toSet().orEmpty(),
            lastVpnBlockedPackages = prefs.getStringSet(KEY_LAST_VPN_PKGS, null)?.toSet().orEmpty(),
            lastScheduleSyncMillis = prefs.getLong(KEY_LAST_SCHEDULE_SYNC, 0L),
            schedules = ScheduleEngine.decodeRules(prefs.getString(KEY_SCHEDULES, null)),
            uiStyle = uiStyle,
            colorMode = colorMode,
            accentHex = AccentOption.normalizeHex(prefs.getString(KEY_ACCENT, AccentOption.DEFAULT_HEX)),
            language = language
        )
    }

    fun update(commit: Boolean = false, transform: (AppSettings) -> AppSettings): AppSettings {
        val updated = transform(_settings.value)
        val next = updated.copy(
            accentHex = AccentOption.normalizeHex(updated.accentHex),
            allowedSystemKeys = updated.allowedSystemKeys.toSet(),
            forceBlockedSystemKeys = updated.forceBlockedSystemKeys.toSet(),
            blockedUserKeys = updated.blockedUserKeys.toSet(),
            appliedShizukuPackages = updated.appliedShizukuPackages.toSet(),
            lastVpnBlockedPackages = updated.lastVpnBlockedPackages.toSet(),
            schedules = updated.schedules.map { it.copy(targetRuleKeys = it.targetRuleKeys.toSet()) }
        )
        val editor = prefs.edit()
            .putBoolean(KEY_ONBOARDING_DONE, next.onboardingCompleted)
            .putString(KEY_BACKEND, next.backend.name)
            .putBoolean(KEY_FIREWALL_ENABLED, next.firewallEnabled)
            .putBoolean(KEY_PROTECT_CRITICAL, next.protectCriticalSystem)
            .putBoolean(KEY_AUTO_BOOT, next.autoStartOnBoot)
            .putBoolean(KEY_ONLY_INTERNET, next.onlyInternetApps)
            .putStringSet(KEY_ALLOWED_SYS, HashSet(next.allowedSystemKeys))
            .putStringSet(KEY_FORCE_BLOCK_SYS, HashSet(next.forceBlockedSystemKeys))
            .putStringSet(KEY_BLOCKED_USER, HashSet(next.blockedUserKeys))
            .putStringSet(KEY_APPLIED_SHIZUKU, HashSet(next.appliedShizukuPackages))
            .putStringSet(KEY_LAST_VPN_PKGS, HashSet(next.lastVpnBlockedPackages))
            .putLong(KEY_LAST_SCHEDULE_SYNC, next.lastScheduleSyncMillis)
            .putString(KEY_SCHEDULES, ScheduleEngine.encodeRules(next.schedules))
            .putString(KEY_UI_STYLE, next.uiStyle.name)
            .putString(KEY_COLOR_MODE, next.colorMode.name)
            .putString(KEY_ACCENT, next.accentHex)
            .putString(KEY_LANGUAGE, next.language.name)
        if (commit) {
            editor.commit()
        } else {
            editor.apply()
        }
        _settings.value = next
        return next
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, fallback: T): T {
        if (name.isNullOrBlank()) return fallback
        return try {
            enumValueOf<T>(name)
        } catch (_: Throwable) {
            fallback
        }
    }

    companion object {
        private const val PREFS_NAME = "notonline_prefs"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_BACKEND = "backend"
        private const val KEY_FIREWALL_ENABLED = "firewall_enabled"
        private const val KEY_PROTECT_CRITICAL = "protect_critical"
        private const val KEY_AUTO_BOOT = "auto_boot"
        private const val KEY_ONLY_INTERNET = "only_internet_apps"
        private const val KEY_ALLOWED_SYS = "allowed_sys_keys"
        private const val KEY_FORCE_BLOCK_SYS = "force_block_sys_keys"
        private const val KEY_BLOCKED_USER = "blocked_user_keys"
        private const val KEY_APPLIED_SHIZUKU = "applied_shizuku_pkgs"
        private const val KEY_LAST_VPN_PKGS = "last_vpn_blocked_pkgs"
        private const val KEY_LAST_SCHEDULE_SYNC = "last_schedule_sync_ms"
        private const val KEY_SCHEDULES = "schedule_rules_v1"
        private const val KEY_UI_STYLE = "ui_style"
        private const val KEY_COLOR_MODE = "color_mode"
        private const val KEY_ACCENT = "accent_hex"
        private const val KEY_LANGUAGE = "language"

        @Volatile
        private var instance: SettingsStore? = null

        // 进程内单例，确保主页、快捷磁贴和 VPN 服务共享同一份状态
        fun getInstance(context: Context): SettingsStore {
            return instance ?: synchronized(this) {
                instance ?: SettingsStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
