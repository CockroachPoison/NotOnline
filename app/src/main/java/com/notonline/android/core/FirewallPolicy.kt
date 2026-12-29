package com.notonline.android.core

import com.notonline.android.model.AppSettings
import com.notonline.android.model.ScheduleAction
import com.notonline.android.model.UidGroup

// 联网规则计算逻辑（纯函数，方便单元测试）
object FirewallPolicy {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    // 关键系统 UID：默认放行，避免整机断网、DNS 失效或系统异常
    val CRITICAL_SYSTEM_UIDS: Set<Int> = setOf(
        0,    // root
        1000, // system
        1001, // phone / radio
        1010, // wifi
        1014, // dhcp
        1051, // netd
        1052, // dns
        1073  // network_stack
    )

    val CRITICAL_SYSTEM_PACKAGES: Set<String> = setOf(
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.android.captiveportallogin",
        "com.google.android.captiveportallogin",
        "com.android.providers.downloads",
        "com.android.providers.downloads.ui",
        "com.android.shell",
        SHIZUKU_PACKAGE
    )

    fun computeRuleKey(uid: Int, sortedPackages: List<String>): String {
        return if (uid < 10000 || sortedPackages.isEmpty()) {
            "uid:$uid"
        } else {
            sortedPackages.first()
        }
    }

    fun isCriticalGroup(uid: Int, packages: List<String>): Boolean {
        if (uid in CRITICAL_SYSTEM_UIDS) return true
        return packages.any { it in CRITICAL_SYSTEM_PACKAGES }
    }

    fun isGroupBaseBlocked(group: UidGroup, settings: AppSettings): Boolean {
        // 自身和 Shizuku 永远不拦截
        if (group.isSelfOrShizuku) return false
        return if (group.isSystem) {
            if (group.ruleKey in settings.allowedSystemKeys) {
                false
            } else if (group.isCriticalProtected && settings.protectCriticalSystem) {
                group.ruleKey in settings.forceBlockedSystemKeys
            } else {
                true
            }
        } else {
            group.ruleKey in settings.blockedUserKeys
        }
    }

    fun isGroupBlocked(
        group: UidGroup,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        // 自身和 Shizuku 永远不拦截
        if (group.isSelfOrShizuku) return false
        val override = ScheduleEngine.resolveScheduledOverride(group.ruleKey, settings.schedules, nowMillis)
        return when (override) {
            ScheduleAction.BLOCK -> true
            ScheduleAction.ALLOW -> false
            null -> isGroupBaseBlocked(group, settings)
        }
    }

    fun toggleGroupAllowed(group: UidGroup, allow: Boolean, settings: AppSettings): AppSettings {
        if (group.isSelfOrShizuku) return settings
        return if (group.isSystem) {
            val allowed = settings.allowedSystemKeys.toMutableSet()
            val forced = settings.forceBlockedSystemKeys.toMutableSet()
            if (allow) {
                forced.remove(group.ruleKey)
                if (!(group.isCriticalProtected && settings.protectCriticalSystem)) {
                    allowed.add(group.ruleKey)
                }
            } else {
                allowed.remove(group.ruleKey)
                if (group.isCriticalProtected && settings.protectCriticalSystem) {
                    forced.add(group.ruleKey)
                }
            }
            settings.copy(
                allowedSystemKeys = allowed,
                forceBlockedSystemKeys = forced
            )
        } else {
            val blocked = settings.blockedUserKeys.toMutableSet()
            if (allow) blocked.remove(group.ruleKey) else blocked.add(group.ruleKey)
            settings.copy(blockedUserKeys = blocked)
        }
    }

    fun collectBlockedUids(
        groups: List<UidGroup>,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<Int> {
        val result = LinkedHashSet<Int>()
        groups.forEach { group ->
            if (isGroupBlocked(group, settings, nowMillis)) {
                result.add(group.uid)
                result.addAll(group.extraUids)
            }
        }
        return result
    }

    fun collectBlockedPackages(
        groups: List<UidGroup>,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<String> {
        val result = LinkedHashSet<String>()
        groups.forEach { group ->
            if (isGroupBlocked(group, settings, nowMillis)) {
                group.packages.forEach { pkg ->
                    result.add(pkg.packageName)
                }
            }
        }
        return result
    }

    // chain3 按 UID 生效：只传声明了联网权限的代表包名，跳过大量无网络 overlay 包以显著提速
    fun collectShizukuRepresentativePackages(
        groups: List<UidGroup>,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<String> {
        val result = LinkedHashSet<String>()
        groups.forEach { group ->
            if (group.requestsInternet && isGroupBlocked(group, settings, nowMillis)) {
                result.add(group.primaryPackage)
            }
        }
        return result
    }
}
