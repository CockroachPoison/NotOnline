package com.notonline.android

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.notonline.android.core.FirewallController
import com.notonline.android.core.FirewallPolicy
import com.notonline.android.core.FirewallScheduler
import com.notonline.android.core.LauncherIconHelper
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.data.AppInventoryLoader
import com.notonline.android.data.SettingsStore
import com.notonline.android.i18n.AppStrings
import com.notonline.android.i18n.LocalStrings
import com.notonline.android.i18n.LocalizedStrings
import com.notonline.android.model.AppSettings
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.ScheduleAction
import com.notonline.android.model.ScheduleRule
import com.notonline.android.model.UidGroup
import com.notonline.android.model.UiStyle
import com.notonline.android.service.FirewallActionService
import com.notonline.android.service.NotOnlineTileService
import com.notonline.android.theme.LocalPalette
import com.notonline.android.theme.NotOnlineTheme
import com.notonline.android.ui.AppsNavIcon
import com.notonline.android.ui.AppsScreen
import com.notonline.android.ui.ClockIcon
import com.notonline.android.ui.HomeNavIcon
import com.notonline.android.ui.HomeScreen
import com.notonline.android.ui.OnboardingScreen
import com.notonline.android.ui.PillButton
import com.notonline.android.ui.ScheduleEditorDialog
import com.notonline.android.ui.SchedulesScreen
import com.notonline.android.ui.SettingsNavIcon
import com.notonline.android.ui.SettingsScreen
import com.notonline.android.ui.bounceClickable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.util.UUID

class MainActivity : ComponentActivity() {

    private lateinit var settingsStore: SettingsStore
    private val notificationsGranted = mutableStateOf(true)
    private val batteryOptIgnored = mutableStateOf(false)
    private val exactAlarmAllowed = mutableStateOf(true)
    private val qsTileAdded = mutableStateOf(false)
    private val launcherIconHidden = mutableStateOf(false)
    private val appGroups = mutableStateOf<List<UidGroup>>(emptyList())
    private val appsLoading = mutableStateOf(true)
    private var reapplyJob: Job? = null
    private var pendingEnableAfterVpn = false
    private var vpnRequestStartMs: Long = 0L
    private var rootInventoryLoaded = false

    private val requestNotifyLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsGranted.value = granted
    }

    private val requestVpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        refreshBackendStatus(FirewallBackend.VPN)
        if (result.resultCode == Activity.RESULT_OK && pendingEnableAfterVpn) {
            pendingEnableAfterVpn = false
            enableAndApply()
        } else {
            pendingEnableAfterVpn = false
            if (result.resultCode != Activity.RESULT_OK) {
                val elapsed = SystemClock.elapsedRealtime() - vpnRequestStartMs
                val alwaysOn = readAlwaysOnVpnPackage()
                if ((!alwaysOn.isNullOrBlank() && alwaysOn != packageName) || elapsed in 0L..350L) {
                    Toast.makeText(
                        this,
                        AppStrings.get(settingsStore.settings.value.language, "toast_vpn_always_on_conflict"),
                        Toast.LENGTH_LONG
                    ).show()
                    openSystemVpnSettings()
                }
            }
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == FirewallController.SHIZUKU_REQUEST_CODE) {
            refreshBackendStatus()
        }
    }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        refreshBackendStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        settingsStore = SettingsStore.getInstance(this)
        notificationsGranted.value = hasNotificationPermission()
        batteryOptIgnored.value = isIgnoringBatteryOpt()
        exactAlarmAllowed.value = FirewallScheduler.canScheduleExactAlarms(this)
        launcherIconHidden.value = LauncherIconHelper.isLauncherIconHidden(this)

        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
        } catch (_: Throwable) {
        }

        loadInventory()
        if (intent?.getBooleanExtra(EXTRA_REQUEST_VPN, false) == true) {
            requestVpnPermission(enableAfter = true)
        }

        setContent {
            val settings by settingsStore.settings.collectAsState()
            val status by FirewallController.status.collectAsState()
            val runtimeState by FirewallController.runtimeState.collectAsState()
            val notifyOk by notificationsGranted
            val batteryOk by batteryOptIgnored
            val exactOk by exactAlarmAllowed
            val tileAdded by qsTileAdded
            val iconHidden by launcherIconHidden
            val groups by appGroups
            val loading by appsLoading
            val schedulerTick by FirewallScheduler.lastTickMillis.collectAsState()
            var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
            var showOnboarding by remember { mutableStateOf(!settings.onboardingCompleted) }
            var activeTab by remember { mutableIntStateOf(0) }
            var editorRule by remember { mutableStateOf<ScheduleRule?>(null) }
            var isNewEditorRule by remember { mutableStateOf(true) }

            LaunchedEffect(schedulerTick) {
                nowMillis = maxOf(System.currentTimeMillis(), schedulerTick)
            }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(5_000L)
                    nowMillis = System.currentTimeMillis()
                    val cur = settingsStore.settings.value
                    if (cur.firewallEnabled &&
                        cur.schedules.any { it.enabled } &&
                        ScheduleEngine.hasBoundaryBetween(cur.schedules, cur.lastScheduleSyncMillis, nowMillis)
                    ) {
                        syncCurrentRules(showToast = false)
                    }
                }
            }

            val blockedSystemCount = remember(groups, settings, nowMillis) {
                groups.count { it.isSystem && FirewallPolicy.isGroupBlocked(it, settings, nowMillis) }
            }
            val blockedUserCount = remember(groups, settings, nowMillis) {
                groups.count { !it.isSystem && FirewallPolicy.isGroupBlocked(it, settings, nowMillis) }
            }
            val enabledScheduleCount = remember(settings.schedules) {
                settings.schedules.count { it.enabled }
            }
            val activeScheduleCount = remember(settings.schedules, settings.firewallEnabled, nowMillis) {
                if (!settings.firewallEnabled) 0
                else settings.schedules.count { ScheduleEngine.isRuleActiveAt(it, nowMillis) }
            }

            NotOnlineTheme(
                uiStyle = settings.uiStyle,
                colorMode = settings.colorMode,
                accentHex = settings.accentHex
            ) {
                CompositionLocalProvider(LocalStrings provides LocalizedStrings(settings.language)) {
                    AnimatedContent(
                        targetState = showOnboarding,
                        transitionSpec = {
                            if (targetState) {
                                (fadeIn(tween(220)) + slideInVertically(tween(240)) { it / 16 }) togetherWith
                                    fadeOut(tween(160))
                            } else {
                                fadeIn(tween(220)) togetherWith
                                    (fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 16 })
                            }
                        },
                        label = "rootPage"
                    ) { onboarding ->
                        if (onboarding) {
                            OnboardingScreen(
                                settings = settings,
                                status = status,
                                notificationsGranted = notifyOk,
                                batteryOptIgnored = batteryOk,
                                qsTileAdded = tileAdded,
                                onSelectBackend = { backend ->
                                    settingsStore.update { it.copy(backend = backend) }
                                    refreshBackendStatus(backend)
                                },
                                onRequestRoot = { refreshBackendStatus(FirewallBackend.ROOT) },
                                onRequestShizuku = { FirewallController.requestShizukuPermission() },
                                onOpenShizuku = { FirewallController.openShizukuApp(this@MainActivity) },
                                onRequestVpn = { requestVpnPermission(enableAfter = false) },
                                onRefresh = { refreshBackendStatus() },
                                onRequestNotify = { requestNotificationPermission() },
                                onRequestBatteryOpt = { requestIgnoreBatteryOptimization() },
                                onAddQuickTile = { requestAddQuickSettingsTile() },
                                onFinish = {
                                    settingsStore.update { it.copy(onboardingCompleted = true) }
                                    showOnboarding = false
                                }
                            )
                        } else {
                            val p = LocalPalette.current
                            val s = LocalStrings.current
                            val pageBg by animateColorAsState(p.pageBg, animationSpec = tween(240), label = "pageBg")
                            val barBg by animateColorAsState(p.floatingBarBg, animationSpec = tween(220), label = "barBg")
                            val barBorder by animateColorAsState(p.floatingBarBorder, animationSpec = tween(220), label = "barBorder")
                            val topPad = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                            val bottomPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

                            val headerBar: @Composable () -> Unit = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val title = when (activeTab) {
                                        0 -> s["app_name"]
                                        1 -> s["page_apps"]
                                        2 -> s["page_schedules"]
                                        else -> s["page_settings"]
                                    }
                                    AnimatedContent(
                                        targetState = title,
                                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                                        label = "pageTitle"
                                    ) { text ->
                                        Text(
                                            text = text,
                                            color = p.textPrimary,
                                            fontSize = 24.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    PillButton(
                                        text = if (settings.uiStyle == UiStyle.MATERIAL) "Material" else "Miuix",
                                        containerColor = p.cardBg,
                                        contentColor = p.textPrimary,
                                        onClick = {
                                            val next = if (settings.uiStyle == UiStyle.MIUIX) UiStyle.MATERIAL else UiStyle.MIUIX
                                            settingsStore.update { it.copy(uiStyle = next) }
                                        }
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(pageBg)
                            ) {
                                AnimatedContent(
                                    targetState = activeTab,
                                    transitionSpec = {
                                        if (targetState > initialState) {
                                            (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 14 }) togetherWith
                                                (fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { -it / 16 })
                                        } else {
                                            (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { -it / 14 }) togetherWith
                                                (fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { it / 16 })
                                        }
                                    },
                                    label = "tabContent"
                                ) { tab ->
                                    when (tab) {
                                        0 -> {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .verticalScroll(rememberScrollState())
                                                    .padding(
                                                        start = 18.dp,
                                                        end = 18.dp,
                                                        top = topPad + 12.dp,
                                                        bottom = bottomPad + 92.dp
                                                    )
                                            ) {
                                                headerBar()
                                                Spacer(modifier = Modifier.height(6.dp))
                                                HomeScreen(
                                                    settings = settings,
                                                    status = status,
                                                    runtimeState = runtimeState,
                                                    blockedSystemCount = blockedSystemCount,
                                                    blockedUserCount = blockedUserCount,
                                                    enabledScheduleCount = enabledScheduleCount,
                                                    activeScheduleCount = activeScheduleCount,
                                                    onToggleFirewall = {
                                                        if (settings.firewallEnabled) {
                                                            disableFirewall()
                                                        } else {
                                                            enableAndApply()
                                                        }
                                                    },
                                                    onSyncRules = {
                                                        syncCurrentRules(showToast = true)
                                                    },
                                                    onOpenOnboarding = { showOnboarding = true },
                                                    onRequestAuth = {
                                                        when (settings.backend) {
                                                            FirewallBackend.ROOT -> refreshBackendStatus(FirewallBackend.ROOT)
                                                            FirewallBackend.SHIZUKU -> FirewallController.requestShizukuPermission()
                                                            FirewallBackend.VPN -> requestVpnPermission(enableAfter = false)
                                                        }
                                                    },
                                                    onOpenShizuku = { FirewallController.openShizukuApp(this@MainActivity) },
                                                    onGoApps = { activeTab = 1 },
                                                    onGoSchedules = { activeTab = 2 },
                                                    onGoSettings = { activeTab = 3 }
                                                )
                                            }
                                        }
                                        1 -> {
                                            AppsScreen(
                                                groups = groups,
                                                loading = loading,
                                                settings = settings,
                                                nowMillis = nowMillis,
                                                topPadding = topPad + 12.dp,
                                                bottomPadding = bottomPad + 92.dp,
                                                headerContent = headerBar,
                                                onToggleGroupAllow = { group, allow ->
                                                    settingsStore.update { cur ->
                                                        FirewallPolicy.toggleGroupAllowed(group, allow, cur)
                                                    }
                                                    scheduleReapplyIfEnabled()
                                                },
                                                onQuickScheduleGroup = { group ->
                                                    val existing = settingsStore.settings.value.schedules.firstOrNull {
                                                        it.targetRuleKeys == setOf(group.ruleKey)
                                                    }
                                                    if (existing != null) {
                                                        editorRule = existing
                                                        isNewEditorRule = false
                                                    } else {
                                                        editorRule = ScheduleRule(
                                                            id = UUID.randomUUID().toString(),
                                                            name = group.primaryLabel,
                                                            enabled = true,
                                                            action = ScheduleAction.BLOCK,
                                                            startMinute = 23 * 60,
                                                            endMinute = 7 * 60,
                                                            daysOfWeek = ScheduleRule.ALL_DAYS_MASK,
                                                            targetRuleKeys = setOf(group.ruleKey)
                                                        )
                                                        isNewEditorRule = true
                                                    }
                                                },
                                                onToggleOnlyInternet = { onlyNet ->
                                                    settingsStore.update { it.copy(onlyInternetApps = onlyNet) }
                                                }
                                            )
                                        }
                                        2 -> {
                                            SchedulesScreen(
                                                settings = settings,
                                                groups = groups,
                                                nowMillis = nowMillis,
                                                exactAlarmAllowed = exactOk,
                                                topPadding = topPad + 12.dp,
                                                bottomPadding = bottomPad + 92.dp,
                                                headerContent = headerBar,
                                                onAddRule = {
                                                    editorRule = ScheduleRule(
                                                        id = UUID.randomUUID().toString(),
                                                        enabled = true,
                                                        action = ScheduleAction.BLOCK,
                                                        startMinute = 23 * 60,
                                                        endMinute = 7 * 60,
                                                        daysOfWeek = ScheduleRule.ALL_DAYS_MASK,
                                                        targetRuleKeys = emptySet()
                                                    )
                                                    isNewEditorRule = true
                                                },
                                                onEditRule = { rule ->
                                                    editorRule = rule
                                                    isNewEditorRule = false
                                                },
                                                onToggleRule = { rule, enabled ->
                                                    val next = settingsStore.update(commit = true) { cur ->
                                                        cur.copy(
                                                            schedules = cur.schedules.map {
                                                                if (it.id == rule.id) it.copy(enabled = enabled) else it
                                                            }
                                                        )
                                                    }
                                                    applyScheduleChangeImmediately(next)
                                                },
                                                onEnableFirewall = { enableAndApply() },
                                                onRequestExactAlarm = { requestExactAlarmPermission() },
                                                onOpenVpnSettings = { openSystemVpnSettings() }
                                            )
                                        }
                                        else -> {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .verticalScroll(rememberScrollState())
                                                    .padding(
                                                        start = 18.dp,
                                                        end = 18.dp,
                                                        top = topPad + 12.dp,
                                                        bottom = bottomPad + 92.dp
                                                    )
                                            ) {
                                                headerBar()
                                                Spacer(modifier = Modifier.height(6.dp))
                                                SettingsScreen(
                                                    settings = settings,
                                                    onUpdate = { transform -> handleSettingsUpdate(transform) },
                                                    onResetSystemWhitelist = {
                                                        settingsStore.update {
                                                            it.copy(allowedSystemKeys = emptySet(), forceBlockedSystemKeys = emptySet())
                                                        }
                                                        Toast.makeText(
                                                            this@MainActivity,
                                                            AppStrings.get(settings.language, "toast_rules_reset"),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        scheduleReapplyIfEnabled()
                                                    },
                                                    onAllowAllUserApps = {
                                                        settingsStore.update { it.copy(blockedUserKeys = emptySet()) }
                                                        Toast.makeText(
                                                            this@MainActivity,
                                                            AppStrings.get(settings.language, "toast_user_cleared"),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        scheduleReapplyIfEnabled()
                                                    },
                                                    batteryOptIgnored = batteryOk,
                                                    onRequestBatteryOpt = { requestIgnoreBatteryOptimization() },
                                                    exactAlarmAllowed = exactOk,
                                                    onRequestExactAlarm = { requestExactAlarmPermission() },
                                                    onOpenVpnSettings = { openSystemVpnSettings() },
                                                    qsTileAdded = tileAdded,
                                                    onAddQuickTile = { requestAddQuickSettingsTile() },
                                                    launcherIconHidden = iconHidden,
                                                    onToggleHideIcon = { hidden ->
                                                        LauncherIconHelper.setLauncherIconHidden(this@MainActivity, hidden)
                                                        launcherIconHidden.value = hidden
                                                    },
                                                    onOpenOnboarding = { showOnboarding = true },
                                                    onOpenChannel = { openTelegramChannel() }
                                                )
                                            }
                                        }
                                    }
                                }

                                // 底部悬浮导航栏
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = bottomPad + 14.dp)
                                        .shadow(14.dp, RoundedCornerShape(26.dp), ambientColor = p.textPrimary.copy(alpha = 0.08f))
                                        .clip(RoundedCornerShape(26.dp))
                                        .background(barBg)
                                        .border(1.dp, barBorder, RoundedCornerShape(26.dp))
                                        .padding(5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    NavTabItem(
                                        label = s["nav_home"],
                                        selected = activeTab == 0,
                                        onClick = { activeTab = 0 },
                                        icon = { color -> HomeNavIcon(color = color, size = 16.dp) }
                                    )
                                    NavTabItem(
                                        label = s["nav_apps"],
                                        selected = activeTab == 1,
                                        onClick = { activeTab = 1 },
                                        icon = { color -> AppsNavIcon(color = color, size = 16.dp) }
                                    )
                                    NavTabItem(
                                        label = s["nav_schedules"],
                                        selected = activeTab == 2,
                                        onClick = { activeTab = 2 },
                                        icon = { color -> ClockIcon(color = color, size = 16.dp, strokeWidth = 1.7.dp) }
                                    )
                                    NavTabItem(
                                        label = s["nav_settings"],
                                        selected = activeTab == 3,
                                        onClick = { activeTab = 3 },
                                        icon = { color -> SettingsNavIcon(color = color, size = 16.dp) }
                                    )
                                }

                                val currentEditor = editorRule
                                if (currentEditor != null) {
                                    ScheduleEditorDialog(
                                        initialRule = currentEditor,
                                        isNewRule = isNewEditorRule,
                                        groups = groups,
                                        onDismiss = { editorRule = null },
                                        onSave = { saved ->
                                            val next = settingsStore.update(commit = true) { cur ->
                                                val list = if (cur.schedules.any { it.id == saved.id }) {
                                                    cur.schedules.map { if (it.id == saved.id) saved else it }
                                                } else {
                                                    cur.schedules + saved
                                                }
                                                cur.copy(schedules = list)
                                            }
                                            editorRule = null
                                            applyScheduleChangeImmediately(next)
                                            Toast.makeText(
                                                this@MainActivity,
                                                AppStrings.get(next.language, "toast_sched_saved"),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        onDelete = if (!isNewEditorRule) {
                                            {
                                                val next = settingsStore.update(commit = true) { cur ->
                                                    cur.copy(schedules = cur.schedules.filterNot { it.id == currentEditor.id })
                                                }
                                                editorRule = null
                                                applyScheduleChangeImmediately(next)
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    AppStrings.get(next.language, "toast_sched_deleted"),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REQUEST_VPN, false)) {
            requestVpnPermission(enableAfter = true)
        }
    }

    override fun onResume() {
        super.onResume()
        val settings = settingsStore.reload()
        notificationsGranted.value = hasNotificationPermission()
        batteryOptIgnored.value = isIgnoringBatteryOpt()
        exactAlarmAllowed.value = FirewallScheduler.canScheduleExactAlarms(this)
        launcherIconHidden.value = LauncherIconHelper.isLauncherIconHidden(this)
        refreshBackendStatus()
        if (settings.firewallEnabled) {
            val now = System.currentTimeMillis()
            FirewallScheduler.syncAlarm(this, settings, afterMillis = now)
            if (settings.schedules.any { it.enabled } &&
                (settings.lastScheduleSyncMillis <= 0L ||
                    ScheduleEngine.hasBoundaryBetween(settings.schedules, settings.lastScheduleSyncMillis, now))
            ) {
                syncCurrentRules(showToast = false)
            }
        }
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
            Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    private fun handleSettingsUpdate(transform: (AppSettings) -> AppSettings) {
        val old = settingsStore.settings.value
        val next = settingsStore.update(transform = transform)
        if (next.language != old.language) {
            rootInventoryLoaded = false
            loadInventory()
        }
        if (next.backend != old.backend) {
            refreshBackendStatus(next.backend)
            if (next.firewallEnabled) {
                scheduleReapplyIfEnabled()
            }
        } else if (next.protectCriticalSystem != old.protectCriticalSystem) {
            scheduleReapplyIfEnabled()
        }
    }

    private fun loadInventory(
        includeRootHidden: Boolean = settingsStore.settings.value.backend == FirewallBackend.ROOT &&
            FirewallController.status.value.isReady
    ) {
        lifecycleScope.launch {
            appsLoading.value = appGroups.value.isEmpty()
            val lang = settingsStore.settings.value.language
            appGroups.value = AppInventoryLoader.loadUidGroups(
                this@MainActivity,
                lang,
                includeRootHidden = includeRootHidden
            )
            if (includeRootHidden) {
                rootInventoryLoaded = true
            }
            appsLoading.value = false
        }
    }

    private fun refreshBackendStatus(overrideBackend: FirewallBackend? = null) {
        val target = overrideBackend ?: settingsStore.settings.value.backend
        lifecycleScope.launch {
            val st = FirewallController.refreshStatus(this@MainActivity, target)
            if (target == FirewallBackend.ROOT && st.isReady && !rootInventoryLoaded) {
                loadInventory(includeRootHidden = true)
            }
        }
    }

    private fun enableAndApply() {
        val cur = settingsStore.settings.value
        if (cur.backend == FirewallBackend.VPN && VpnService.prepare(this) != null) {
            requestVpnPermission(enableAfter = true)
            return
        }
        lifecycleScope.launch {
            val status = FirewallController.refreshStatus(this@MainActivity, cur.backend)
            if (!status.isReady) {
                Toast.makeText(
                    this@MainActivity,
                    AppStrings.get(cur.language, "toast_need_auth"),
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            settingsStore.update(commit = true) { it.copy(firewallEnabled = true) }
            val list = appGroups.value.ifEmpty {
                val loadRoot = cur.backend == FirewallBackend.ROOT
                AppInventoryLoader.loadUidGroups(this@MainActivity, cur.language, includeRootHidden = loadRoot)
                    .also {
                        appGroups.value = it
                        if (loadRoot) rootInventoryLoaded = true
                    }
            }
            val res = FirewallController.applyFirewall(this@MainActivity, settingsStore, settingsStore.settings.value, list)
            if (res.isFailure) {
                settingsStore.update(commit = true) { it.copy(firewallEnabled = false) }
            }
        }
    }

    private fun disableFirewall() {
        reapplyJob?.cancel()
        settingsStore.update(commit = true) { it.copy(firewallEnabled = false) }
        lifecycleScope.launch {
            FirewallController.disableFirewall(this@MainActivity, settingsStore, settingsStore.settings.value)
        }
    }

    private fun syncCurrentRules(showToast: Boolean) {
        val cur = settingsStore.settings.value
        if (!cur.firewallEnabled) {
            enableAndApply()
            return
        }
        lifecycleScope.launch {
            val list = appGroups.value.ifEmpty {
                val loadRoot = cur.backend == FirewallBackend.ROOT
                AppInventoryLoader.loadUidGroups(this@MainActivity, cur.language, includeRootHidden = loadRoot)
                    .also {
                        appGroups.value = it
                        if (loadRoot) rootInventoryLoaded = true
                    }
            }
            val res = FirewallController.applyFirewall(this@MainActivity, settingsStore, settingsStore.settings.value, list)
            if (showToast && res.isSuccess) {
                Toast.makeText(
                    this@MainActivity,
                    AppStrings.get(cur.language, "toast_synced"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun applyScheduleChangeImmediately(next: AppSettings) {
        val now = System.currentTimeMillis()
        FirewallScheduler.syncAlarm(this@MainActivity, next, afterMillis = now)
        if (next.firewallEnabled) {
            if (!FirewallActionService.startScheduleSync(this@MainActivity, now)) {
                syncCurrentRules(showToast = false)
            }
        }
    }

    private fun scheduleReapplyIfEnabled() {
        if (!settingsStore.settings.value.firewallEnabled) return
        reapplyJob?.cancel()
        reapplyJob = lifecycleScope.launch {
            delay(350L)
            val cur = settingsStore.settings.value
            if (!cur.firewallEnabled) return@launch
            val list = appGroups.value.ifEmpty {
                val loadRoot = cur.backend == FirewallBackend.ROOT
                AppInventoryLoader.loadUidGroups(this@MainActivity, cur.language, includeRootHidden = loadRoot)
                    .also {
                        appGroups.value = it
                        if (loadRoot) rootInventoryLoaded = true
                    }
            }
            FirewallController.applyFirewall(this@MainActivity, settingsStore, cur, list)
        }
    }

    private fun readAlwaysOnVpnPackage(): String? {
        return try {
            Settings.Secure.getString(contentResolver, "always_on_vpn_app")
        } catch (_: Throwable) {
            null
        }
    }

    private fun requestVpnPermission(enableAfter: Boolean) {
        val alwaysOn = readAlwaysOnVpnPackage()
        if (!alwaysOn.isNullOrBlank() && alwaysOn != packageName) {
            Toast.makeText(
                this,
                AppStrings.get(settingsStore.settings.value.language, "toast_vpn_always_on_conflict"),
                Toast.LENGTH_LONG
            ).show()
            openSystemVpnSettings()
            return
        }
        val intent = try {
            VpnService.prepare(this)
        } catch (_: Throwable) {
            Toast.makeText(
                this,
                AppStrings.get(settingsStore.settings.value.language, "toast_vpn_always_on_conflict"),
                Toast.LENGTH_LONG
            ).show()
            openSystemVpnSettings()
            return
        }
        if (intent == null) {
            refreshBackendStatus(FirewallBackend.VPN)
            if (enableAfter) enableAndApply()
        } else {
            pendingEnableAfterVpn = enableAfter
            vpnRequestStartMs = SystemClock.elapsedRealtime()
            try {
                requestVpnLauncher.launch(intent)
            } catch (_: Throwable) {
                pendingEnableAfterVpn = false
                Toast.makeText(
                    this,
                    AppStrings.get(settingsStore.settings.value.language, "toast_vpn_always_on_conflict"),
                    Toast.LENGTH_LONG
                ).show()
                openSystemVpnSettings()
            }
        }
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestAddQuickSettingsTile() {
        val lang = settingsStore.settings.value.language
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = getSystemService(StatusBarManager::class.java)
            if (sbm == null) {
                Toast.makeText(this, AppStrings.get(lang, "qs_tile_toast_manual"), Toast.LENGTH_SHORT).show()
                return
            }
            sbm.requestAddTileService(
                ComponentName(this, NotOnlineTileService::class.java),
                AppStrings.get(lang, "app_name"),
                Icon.createWithResource(this, R.drawable.ic_tile_shield),
                mainExecutor
            ) { resultCode ->
                when (resultCode) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                        qsTileAdded.value = true
                        Toast.makeText(this, AppStrings.get(lang, "qs_tile_toast_added"), Toast.LENGTH_SHORT).show()
                    }
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                        qsTileAdded.value = true
                        Toast.makeText(this, AppStrings.get(lang, "qs_tile_toast_exists"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            Toast.makeText(this, AppStrings.get(lang, "qs_tile_toast_manual"), Toast.LENGTH_LONG).show()
        }
    }

    private fun isIgnoringBatteryOpt(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestIgnoreBatteryOptimization() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
            }
        }
    }

    private fun requestExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Throwable) {
                try {
                    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(fallback)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun openSystemVpnSettings() {
        try {
            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        } catch (_: Throwable) {
        }
    }

    private fun openTelegramChannel() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/CockroachPoison")))
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val EXTRA_REQUEST_VPN = "request_vpn"
    }
}

@Composable
private fun NavTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val p = LocalPalette.current
    val bg by animateColorAsState(
        targetValue = if (selected) p.accentContainer else Color.Transparent,
        animationSpec = tween(200),
        label = "navBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) p.onAccentContainer else p.textSecondary,
        animationSpec = tween(200),
        label = "navFg"
    )
    Row(
        modifier = Modifier
            .bounceClickable(pressedScale = 0.94f, onClick = onClick)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon(fg)
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
