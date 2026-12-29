package com.notonline.android

import com.notonline.android.core.FirewallPolicy
import com.notonline.android.core.FirewallScriptBuilder
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.data.RootPackageInventory
import com.notonline.android.i18n.AppStrings
import com.notonline.android.model.AccentOption
import com.notonline.android.model.AppLanguage
import com.notonline.android.model.AppPackageInfo
import com.notonline.android.model.AppSettings
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.ScheduleAction
import com.notonline.android.model.ScheduleRule
import com.notonline.android.model.ThemeColorMode
import com.notonline.android.model.UidGroup
import com.notonline.android.model.UiStyle
import com.notonline.android.theme.buildPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NotOnlineUnitTests {

    private fun group(
        uid: Int,
        pkg: String,
        isSystem: Boolean,
        critical: Boolean = false,
        selfOrShizuku: Boolean = false,
        extraPkgs: List<String> = emptyList()
    ): UidGroup {
        val all = (listOf(pkg) + extraPkgs).sorted()
        return UidGroup(
            uid = uid,
            ruleKey = FirewallPolicy.computeRuleKey(uid, all),
            primaryLabel = pkg,
            primaryPackage = all.first(),
            packages = all.map { AppPackageInfo(it, it, isSystem, true) },
            isSystem = isSystem,
            isCriticalProtected = critical,
            isSelfOrShizuku = selfOrShizuku,
            requestsInternet = true
        )
    }

    @Test
    fun testDefaultSettingsAndRuleKey() {
        val defaults = AppSettings()
        assertEquals(FirewallBackend.ROOT, defaults.backend)
        assertFalse(defaults.firewallEnabled)
        assertTrue(defaults.protectCriticalSystem)
        assertFalse(defaults.onboardingCompleted)

        assertEquals("uid:1000", FirewallPolicy.computeRuleKey(1000, listOf("android", "com.android.settings")))
        assertEquals("com.example.app", FirewallPolicy.computeRuleKey(10234, listOf("com.example.app")))
    }

    @Test
    fun testFirewallPolicyTruthTable() {
        val sysNormal = group(10050, "com.vendor.ads", isSystem = true)
        val sysCritical = group(1000, "android", isSystem = true, critical = true)
        val userNormal = group(10200, "com.chat.app", isSystem = false)
        val selfGroup = group(10300, "com.notonline.android", isSystem = false, selfOrShizuku = true)

        val def = AppSettings()
        assertTrue(FirewallPolicy.isGroupBlocked(sysNormal, def))
        assertFalse(FirewallPolicy.isGroupBlocked(sysCritical, def))
        assertFalse(FirewallPolicy.isGroupBlocked(userNormal, def))
        assertFalse(FirewallPolicy.isGroupBlocked(selfGroup, def))

        // 关闭关键系统保护后，关键 UID 也默认禁网
        val strict = def.copy(protectCriticalSystem = false)
        assertTrue(FirewallPolicy.isGroupBlocked(sysCritical, strict))

        // 白名单放行系统应用
        val sysAllowed = FirewallPolicy.toggleGroupAllowed(sysNormal, allow = true, def)
        assertFalse(FirewallPolicy.isGroupBlocked(sysNormal, sysAllowed))

        // 强制禁网关键系统组件
        val criticalForced = FirewallPolicy.toggleGroupAllowed(sysCritical, allow = false, def)
        assertTrue(FirewallPolicy.isGroupBlocked(sysCritical, criticalForced))

        // 用户应用手动禁网再放行
        val userBlocked = FirewallPolicy.toggleGroupAllowed(userNormal, allow = false, def)
        assertTrue(FirewallPolicy.isGroupBlocked(userNormal, userBlocked))
        val userUnblocked = FirewallPolicy.toggleGroupAllowed(userNormal, allow = true, userBlocked)
        assertFalse(FirewallPolicy.isGroupBlocked(userNormal, userUnblocked))

        // 自身/Shizuku 无法被禁网
        val selfTryBlock = FirewallPolicy.toggleGroupAllowed(selfGroup, allow = false, def)
        assertFalse(FirewallPolicy.isGroupBlocked(selfGroup, selfTryBlock))

        val noNetSys = group(10099, "com.vendor.overlay", isSystem = true).copy(requestsInternet = false)
        val all = listOf(sysNormal, sysCritical, userNormal, selfGroup, noNetSys)
        val combined = FirewallPolicy.toggleGroupAllowed(userNormal, allow = false, def)
        assertEquals(setOf(10050, 10099, 10200), FirewallPolicy.collectBlockedUids(all, combined))
        assertEquals(setOf("com.vendor.ads", "com.vendor.overlay", "com.chat.app"), FirewallPolicy.collectBlockedPackages(all, combined))
        assertEquals(setOf("com.vendor.ads", "com.chat.app"), FirewallPolicy.collectShizukuRepresentativePackages(all, combined))
    }

    @Test
    fun testScriptBuilderRootAndShizuku() {
        val apply = FirewallScriptBuilder.buildRootApplyScript(
            blockedUids = setOf(10050, 10010, 10300, -1),
            selfUid = 10300,
            prevChain3Packages = setOf("com.old.a", "bad;rm"),
            nextChain3Packages = setOf("com.vendor.ads", "bad|id")
        )
        assertTrue(apply.contains("NOTONLINE_OUT"))
        assertFalse(apply.contains("-o lo -j RETURN"))
        assertTrue(apply.contains("iptables-restore"))
        assertTrue(apply.contains("filter"))
        assertTrue(apply.contains("mangle"))
        assertTrue(apply.contains("UID_LIST=\"10010 10050\""))
        assertFalse(apply.contains("10300"))
        assertTrue(apply.contains("REJECT --reject-with icmp-port-unreachable"))
        assertTrue(apply.contains("cmd connectivity get-chain3-enabled"))
        assertTrue(apply.contains("CHAIN3:OK_INC"))
        assertTrue(apply.contains("CHAIN3:OK_FULL"))
        assertTrue(apply.contains("wait"))
        assertTrue(apply.contains("cmd connectivity set-chain3-enabled true"))
        assertTrue(apply.contains("cmd connectivity set-package-networking-enabled true com.old.a"))
        assertTrue(apply.contains("cmd connectivity set-package-networking-enabled false com.vendor.ads"))
        assertFalse(apply.contains("bad;rm"))
        assertFalse(apply.contains("bad|id"))
        assertTrue(apply.contains("echo OK:2"))

        val clear = FirewallScriptBuilder.buildRootClearScript(setOf("com.vendor.ads"))
        assertTrue(clear.contains("clear_table iptables filter"))
        assertTrue(clear.contains("clear_table iptables mangle"))
        assertTrue(clear.contains("clear_table ip6tables filter"))
        assertTrue(clear.contains("clear_table ip6tables mangle"))
        assertTrue(clear.contains("cmd connectivity set-chain3-enabled false"))
        assertTrue(clear.contains("cmd connectivity set-package-networking-enabled true com.vendor.ads"))
        assertTrue(clear.indexOf("set-chain3-enabled false") < clear.indexOf("set-package-networking-enabled true com.vendor.ads"))
        assertTrue(clear.contains("echo OK:CLEARED"))

        val shizukuApply = FirewallScriptBuilder.buildShizukuApplyCommands(
            prevPackages = setOf("com.old.a", "com.keep.b", "bad;rm -rf /"),
            nextPackages = setOf("com.keep.b", "com.new.c", "bad|id")
        )
        assertEquals(
            listOf(
                "cmd connectivity set-chain3-enabled true",
                "cmd connectivity set-package-networking-enabled true com.old.a",
                "cmd connectivity set-package-networking-enabled false com.new.c"
            ),
            shizukuApply
        )

        val shizukuClear = FirewallScriptBuilder.buildShizukuClearCommands(setOf("com.keep.b", "bad`cmd`"))
        assertEquals(
            listOf(
                "cmd connectivity set-chain3-enabled false",
                "cmd connectivity set-package-networking-enabled true com.keep.b"
            ),
            shizukuClear
        )
    }

    @Test
    fun testLocalizationAndTheme() {
        assertEquals(AppStrings.zhCn.keys, AppStrings.enUs.keys)
        assertEquals("我没有联网", AppStrings.get(AppLanguage.ZH_CN, "app_name"))
        assertEquals("NotOnline", AppStrings.get(AppLanguage.EN_US, "app_name"))
        assertEquals("VPN", AppStrings.get(AppLanguage.ZH_CN, "onb_vpn"))
        assertEquals("VPN", AppStrings.get(AppLanguage.EN_US, "onb_vpn"))
        for ((k, v) in AppStrings.zhCn) {
            assertFalse("Unexpected SukiSU in $k", v.lowercase().contains("sukisu"))
            assertFalse("Unexpected offline text in $k", v.contains("离线"))
        }
        for ((k, v) in AppStrings.enUs) {
            assertFalse("Unexpected SukiSU in $k", v.lowercase().contains("sukisu"))
            assertFalse("Unexpected offline text in $k", v.lowercase().contains("offline"))
        }

        assertEquals("#4FAF50", AccentOption.normalizeHex(null))
        assertEquals("#2196F3", AccentOption.normalizeHex("2196f3"))

        val miuixLight = buildPalette(UiStyle.MIUIX, ThemeColorMode.LIGHT, "#4FAF50", systemDark = false)
        val matPure = buildPalette(UiStyle.MATERIAL, ThemeColorMode.PURE_BLACK, "#2196F3", systemDark = false)
        assertFalse(miuixLight.isDark)
        assertTrue(matPure.isPureBlack)
        assertTrue(matPure.heroRadius > miuixLight.heroRadius)
        assertNotEquals(miuixLight.pageBg, matPure.pageBg)
    }

    @Test
    fun testRootPackageInventoryParsing() {
        val sample = """
            ===SYS===
            package:/product/app/TasWallet/TasWallet.apk=com.heytap.tas uid:10217
            package:/system_ext/priv-app/SystemUI/SystemUI.apk=com.android.systemui uid:10236,1010236
            ===USER===
            package:/data/app/~~WFoDsAHN0wLxcw4jSZHPTQ==/com.naaammme.bbspace-gG_W--bcCMSme920HIL7sQ==/base.apk=com.naaammme.bbspace uid:10475
            ===PKGLIST===
            com.heytap.tas 10217 0 /data/user/0/com.heytap.tas platform:targetSdkVersion=34 3003,1007
            com.naaammme.bbspace 10475 0 /data/user/0/com.naaammme.bbspace default:targetSdkVersion=35 none
            com.hidden.onlydisk 10512 0 /data/user/0/com.hidden.onlydisk default:targetSdkVersion=35 3003
        """.trimIndent()
        val parsed = RootPackageInventory.parseRootInventoryOutput(sample)
        assertEquals(4, parsed.size)

        val tas = parsed["com.heytap.tas"]!!
        assertEquals(10217, tas.uid)
        assertTrue(tas.isSystem)
        assertEquals("/product/app/TasWallet/TasWallet.apk", tas.apkPath)
        assertEquals(true, tas.hasInetGid)

        val sysUi = parsed["com.android.systemui"]!!
        assertEquals(10236, sysUi.uid)
        assertEquals(setOf(1010236), sysUi.extraUids)
        assertTrue(sysUi.isSystem)

        val extraGroup = group(10236, "com.android.systemui", isSystem = true).copy(extraUids = setOf(1010236))
        assertEquals(setOf(10236, 1010236), FirewallPolicy.collectBlockedUids(listOf(extraGroup), AppSettings()))

        val bb = parsed["com.naaammme.bbspace"]!!
        assertEquals(10475, bb.uid)
        assertFalse(bb.isSystem)
        assertEquals(
            "/data/app/~~WFoDsAHN0wLxcw4jSZHPTQ==/com.naaammme.bbspace-gG_W--bcCMSme920HIL7sQ==/base.apk",
            bb.apkPath
        )
        assertEquals(false, bb.hasInetGid)

        val diskOnly = parsed["com.hidden.onlydisk"]!!
        assertEquals(10512, diskOnly.uid)
        assertFalse(diskOnly.isSystem)
        assertEquals(true, diskOnly.hasInetGid)
    }

    @Test
    fun testScheduleEngineAndPolicyOverride() {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        fun ts(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int): Long {
            return Calendar.getInstance(tz).apply {
                set(year, month1Based - 1, day, hour, minute, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }

        // 2026-12-28 是周一，2027-01-01 是周五，2027-01-02 是周六，2027-01-04 是周一
        val dayRule = ScheduleRule(
            id = "r_day",
            name = "Work Block",
            enabled = true,
            action = ScheduleAction.BLOCK,
            startMinute = 9 * 60,
            endMinute = 18 * 60,
            daysOfWeek = ScheduleRule.WEEKDAYS_MASK,
            targetRuleKeys = setOf("com.chat.app")
        )
        assertTrue(ScheduleEngine.isRuleActiveAt(dayRule, ts(2026, 12, 28, 9, 0), tz))
        assertTrue(ScheduleEngine.isRuleActiveAt(dayRule, ts(2026, 12, 28, 17, 59), tz))
        assertFalse(ScheduleEngine.isRuleActiveAt(dayRule, ts(2026, 12, 28, 18, 0), tz))
        assertFalse(ScheduleEngine.isRuleActiveAt(dayRule, ts(2026, 12, 28, 8, 59), tz))
        assertFalse(ScheduleEngine.isRuleActiveAt(dayRule, ts(2027, 1, 2, 12, 0), tz))

        val nightRule = ScheduleRule(
            id = "r_night",
            name = "Night Block",
            enabled = true,
            action = ScheduleAction.BLOCK,
            startMinute = 23 * 60,
            endMinute = 7 * 60,
            daysOfWeek = ScheduleRule.WEEKDAYS_MASK,
            targetRuleKeys = setOf("com.chat.app")
        )
        assertTrue(ScheduleEngine.isRuleActiveAt(nightRule, ts(2027, 1, 1, 23, 30), tz))
        assertTrue(ScheduleEngine.isRuleActiveAt(nightRule, ts(2027, 1, 2, 6, 59), tz))
        assertFalse(ScheduleEngine.isRuleActiveAt(nightRule, ts(2027, 1, 2, 7, 0), tz))
        assertFalse(ScheduleEngine.isRuleActiveAt(nightRule, ts(2026, 12, 28, 6, 0), tz))

        // 下一次边界时间计算
        assertEquals(
            ts(2026, 12, 28, 18, 0),
            ScheduleEngine.findNextBoundaryMillis(listOf(dayRule), ts(2026, 12, 28, 10, 0), tz)
        )
        assertEquals(
            ts(2027, 1, 2, 7, 0),
            ScheduleEngine.findNextBoundaryMillis(listOf(nightRule), ts(2027, 1, 1, 23, 30), tz)
        )
        assertEquals(
            ts(2027, 1, 4, 23, 0),
            ScheduleEngine.findNextBoundaryMillis(listOf(nightRule), ts(2027, 1, 2, 7, 0), tz)
        )
        assertNull(ScheduleEngine.findNextBoundaryMillis(listOf(nightRule.copy(enabled = false)), ts(2027, 1, 1, 12, 0), tz))
        assertNull(ScheduleEngine.findNextBoundaryMillis(emptyList(), ts(2027, 1, 1, 12, 0), tz))

        // 策略覆盖：禁网优先于放行，自身/Shizuku 永不拦截
        val userApp = group(10200, "com.chat.app", isSystem = false)
        val sysApp = group(10050, "com.vendor.ads", isSystem = true)
        val selfGroup = group(10300, "com.notonline.android", isSystem = false, selfOrShizuku = true)

        val allowSysRule = ScheduleRule(
            id = "r_allow_sys",
            name = "Allow Ads",
            enabled = true,
            action = ScheduleAction.ALLOW,
            startMinute = 9 * 60,
            endMinute = 18 * 60,
            daysOfWeek = ScheduleRule.ALL_DAYS_MASK,
            targetRuleKeys = setOf("com.vendor.ads", "com.chat.app", "com.notonline.android")
        )
        val blockSelfAndChat = ScheduleRule(
            id = "r_block_self",
            name = "Block Overlap",
            enabled = true,
            action = ScheduleAction.BLOCK,
            startMinute = 9 * 60,
            endMinute = 18 * 60,
            daysOfWeek = ScheduleRule.ALL_DAYS_MASK,
            targetRuleKeys = setOf("com.chat.app", "com.notonline.android")
        )
        val cfg = AppSettings(schedules = listOf(allowSysRule, blockSelfAndChat))
        val inside = ts(2026, 12, 28, 12, 0)
        val outside = ts(2026, 12, 28, 20, 0)

        assertTrue(FirewallPolicy.isGroupBlocked(userApp, cfg, inside))
        assertFalse(FirewallPolicy.isGroupBlocked(userApp, cfg, outside))
        assertFalse(FirewallPolicy.isGroupBlocked(sysApp, cfg, inside))
        assertTrue(FirewallPolicy.isGroupBlocked(sysApp, cfg, outside))
        assertFalse(FirewallPolicy.isGroupBlocked(selfGroup, cfg, inside))
        assertEquals(setOf(10200), FirewallPolicy.collectBlockedUids(listOf(userApp, sysApp, selfGroup), cfg, inside))
        assertEquals(setOf(10050), FirewallPolicy.collectBlockedUids(listOf(userApp, sysApp, selfGroup), cfg, outside))

        // 序列化与反序列化（含中文、特殊字符与坏行容错）
        val special = ScheduleRule(
            id = "id-1",
            name = "夜间|断网,测试\n换行",
            enabled = true,
            action = ScheduleAction.ALLOW,
            startMinute = 22 * 60 + 15,
            endMinute = 6 * 60 + 45,
            daysOfWeek = ScheduleRule.WEEKENDS_MASK,
            targetRuleKeys = setOf("com.a.app", "uid:1000")
        )
        val encoded = ScheduleEngine.encodeRules(listOf(special)) + "\nbad_line|only_two\nv1|broken|x|ALLOW|0|10|1|a|b"
        val decoded = ScheduleEngine.decodeRules(encoded)
        assertEquals(1, decoded.size)
        assertEquals(special, decoded.first())
    }

    @Test
    fun testAppPickerBulkAndDragSelection() {
        val userKeys = listOf("u1", "u2", "u3", "u4", "u5")
        val sysKeys = listOf("s1", "s2")

        // 全选仅叠加当前可见列表
        val afterUserAll = ScheduleEngine.applySelectAll(setOf("s1"), userKeys)
        assertEquals(setOf("s1", "u1", "u2", "u3", "u4", "u5"), afterUserAll)

        // 当前列表有已选项时，全不选只清空当前列表
        val afterClearUser = ScheduleEngine.applyDeselectAll(afterUserAll, userKeys)
        assertEquals(setOf("s1"), afterClearUser)

        // 当前列表无已选项时，全不选兜底清空全部
        val afterClearFallback = ScheduleEngine.applyDeselectAll(setOf("s1", "s2"), userKeys)
        assertTrue(afterClearFallback.isEmpty())

        // 滑动多选：正向选中、回退收缩、反向选中、取消选中、越界保护
        val forward = ScheduleEngine.computeDragSelection(setOf("s1"), userKeys, 1, 3, selectMode = true)
        assertEquals(setOf("s1", "u2", "u3", "u4"), forward)

        val backtrack = ScheduleEngine.computeDragSelection(setOf("s1"), userKeys, 1, 2, selectMode = true)
        assertEquals(setOf("s1", "u2", "u3"), backtrack)

        val upward = ScheduleEngine.computeDragSelection(emptySet(), userKeys, 3, 1, selectMode = true)
        assertEquals(setOf("u2", "u3", "u4"), upward)

        val deselect = ScheduleEngine.computeDragSelection(userKeys.toSet() + sysKeys, userKeys, 0, 2, selectMode = false)
        assertEquals(setOf("u4", "u5", "s1", "s2"), deselect)

        assertEquals(setOf("u1"), ScheduleEngine.computeDragSelection(setOf("u1"), userKeys, -1, 2, selectMode = true))
        assertEquals(setOf("u1"), ScheduleEngine.computeDragSelection(setOf("u1"), emptyList(), 0, 0, selectMode = true))
    }
}
