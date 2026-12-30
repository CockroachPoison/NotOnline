package com.notonline.android.model

// 防火墙拦截方式：默认 Root（iptables），支持 Shizuku（Android 13+）和免 Root 本地 VPN
enum class FirewallBackend {
    ROOT,
    SHIZUKU,
    VPN
}

enum class BackendReadyState {
    READY,
    NEED_PERMISSION,
    SHIZUKU_NOT_RUNNING,
    SHIZUKU_NOT_INSTALLED,
    SHIZUKU_UNSUPPORTED,
    ROOT_NOT_FOUND
}

data class BackendStatus(
    val backend: FirewallBackend,
    val state: BackendReadyState
) {
    val isReady: Boolean get() = state == BackendReadyState.READY
}

enum class UiStyle {
    MIUIX,
    MATERIAL
}

enum class ThemeColorMode {
    SYSTEM,
    LIGHT,
    DARK,
    PURE_BLACK
}

enum class AppLanguage {
    SYSTEM,
    ZH_CN,
    EN_US
}

data class AccentOption(
    val nameKey: String,
    val hex: String
) {
    companion object {
        const val DEFAULT_HEX = "#4FAF50"

        val presets = listOf(
            AccentOption("accent_green", "#4FAF50"),
            AccentOption("accent_blue", "#2196F3"),
            AccentOption("accent_teal", "#009688"),
            AccentOption("accent_sakura", "#FF9CA8"),
            AccentOption("accent_purple", "#9C27B0"),
            AccentOption("accent_orange", "#FF9800"),
            AccentOption("accent_red", "#F44336"),
            AccentOption("accent_slate", "#607D8F")
        )

        fun normalizeHex(input: String?): String {
            if (input.isNullOrBlank()) return DEFAULT_HEX
            var cleaned = input.trim()
            if (!cleaned.startsWith("#")) {
                cleaned = "#$cleaned"
            }
            if (cleaned.length == 7 && cleaned.substring(1).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                return cleaned.uppercase()
            }
            return DEFAULT_HEX
        }
    }
}

data class AppPackageInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val requestsInternet: Boolean,
    val apkPath: String? = null,
    val extraUids: Set<Int> = emptySet()
)

data class UidGroup(
    val uid: Int,
    val ruleKey: String,
    val primaryLabel: String,
    val primaryPackage: String,
    val packages: List<AppPackageInfo>,
    val isSystem: Boolean,
    val isCriticalProtected: Boolean,
    val isSelfOrShizuku: Boolean,
    val requestsInternet: Boolean,
    val primaryApkPath: String? = null,
    val extraUids: Set<Int> = emptySet()
)

enum class ScheduleAction {
    BLOCK,
    ALLOW
}

data class ScheduleRule(
    val id: String,
    val name: String = "",
    val enabled: Boolean = true,
    val action: ScheduleAction = ScheduleAction.BLOCK,
    val startMinute: Int = 23 * 60,
    val endMinute: Int = 7 * 60,
    val daysOfWeek: Int = ALL_DAYS_MASK,
    val targetRuleKeys: Set<String> = emptySet()
) {
    companion object {
        const val ALL_DAYS_MASK = 0x7F
        const val WEEKDAYS_MASK = 0x1F
        const val WEEKENDS_MASK = 0x60
    }
}

data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val backend: FirewallBackend = FirewallBackend.ROOT,
    val firewallEnabled: Boolean = false,
    val protectCriticalSystem: Boolean = true,
    val autoStartOnBoot: Boolean = false,
    val onlyInternetApps: Boolean = true,
    val allowedSystemKeys: Set<String> = emptySet(),
    val forceBlockedSystemKeys: Set<String> = emptySet(),
    val blockedUserKeys: Set<String> = emptySet(),
    val appliedShizukuPackages: Set<String> = emptySet(),
    val lastVpnBlockedPackages: Set<String> = emptySet(),
    val lastScheduleSyncMillis: Long = 0L,
    val schedules: List<ScheduleRule> = emptyList(),
    val uiStyle: UiStyle = UiStyle.MIUIX,
    val colorMode: ThemeColorMode = ThemeColorMode.SYSTEM,
    val accentHex: String = AccentOption.DEFAULT_HEX,
    val language: AppLanguage = AppLanguage.SYSTEM
)

sealed interface FirewallRuntimeState {
    data object Idle : FirewallRuntimeState
    data object Applying : FirewallRuntimeState
    data class Active(
        val backend: FirewallBackend,
        val blockedUidCount: Int,
        val blockedPkgCount: Int
    ) : FirewallRuntimeState
    data class Error(val messageKey: String, val detail: String = "") : FirewallRuntimeState
}
