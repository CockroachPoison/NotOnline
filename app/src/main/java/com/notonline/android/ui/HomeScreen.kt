package com.notonline.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notonline.android.i18n.LocalStrings
import com.notonline.android.model.AppSettings
import com.notonline.android.model.BackendReadyState
import com.notonline.android.model.BackendStatus
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.FirewallRuntimeState
import com.notonline.android.model.UiStyle
import com.notonline.android.theme.LocalPalette

@Composable
fun HomeScreen(
    settings: AppSettings,
    status: BackendStatus,
    runtimeState: FirewallRuntimeState,
    blockedSystemCount: Int,
    blockedUserCount: Int,
    enabledScheduleCount: Int,
    activeScheduleCount: Int,
    onToggleFirewall: () -> Unit,
    onSyncRules: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onRequestAuth: () -> Unit,
    onOpenShizuku: () -> Unit,
    onGoApps: () -> Unit,
    onGoSchedules: () -> Unit,
    onGoSettings: () -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current
    val isActive = settings.firewallEnabled || runtimeState is FirewallRuntimeState.Active
    val isApplying = runtimeState is FirewallRuntimeState.Applying
    val isMaterial = p.uiStyle == UiStyle.MATERIAL
    val modeName = backendDisplayName(settings.backend, s)

    Column(modifier = Modifier.fillMaxWidth()) {
        val heroRadius by animateDpAsState(targetValue = p.heroRadius, animationSpec = tween(260), label = "heroRadius")
        val heroBg by animateColorAsState(if (isActive) p.heroActiveBg else p.heroIdleBg, animationSpec = tween(260), label = "heroBg")
        val heroFg by animateColorAsState(if (isActive) p.heroActiveFg else p.heroIdleFg, animationSpec = tween(260), label = "heroFg")
        val heroSubFg by animateColorAsState(if (isActive) p.heroActiveSubFg else p.heroIdleSubFg, animationSpec = tween(260), label = "heroSubFg")
        val heroDecor by animateColorAsState(if (isActive) p.heroActiveDecor else p.heroIdleDecor, animationSpec = tween(260), label = "heroDecor")
        val heroBorder by animateColorAsState(p.cardBorder, animationSpec = tween(220), label = "heroBorder")
        val heroShape = RoundedCornerShape(heroRadius)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 152.dp)
                .clip(heroShape)
                .background(heroBg)
                .then(
                    if (heroBorder.alpha > 0f) Modifier.border(1.dp, heroBorder, heroShape)
                    else Modifier
                )
        ) {
            Crossfade(
                targetState = isMaterial,
                animationSpec = tween(240),
                modifier = Modifier.matchParentSize(),
                label = "heroDecorStyle"
            ) { material ->
                Box(modifier = Modifier.matchParentSize()) {
                    if (material) {
                        ConcentricRingsDecor(color = heroDecor, modifier = Modifier.matchParentSize())
                    } else {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = 22.dp, y = 24.dp)
                                .alpha(0.18f)
                        ) {
                            if (isActive) {
                                CheckCircleDecor(color = heroDecor, size = 132.dp)
                            } else {
                                ShieldSlashIcon(color = heroDecor, size = 124.dp, strokeWidth = 9.dp)
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 152.dp)
                    .padding(20.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        StatusPill(
                            text = modeName,
                            containerColor = if (isActive) p.heroTagBg else p.elevatedBg,
                            contentColor = if (isActive) p.heroTagFg else p.textSecondary
                        )
                        if (!status.isReady && !isActive) {
                            StatusPill(
                                text = backendStateText(status.state, s),
                                containerColor = p.dangerBg,
                                contentColor = p.dangerFg
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = isActive,
                        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.86f, animationSpec = tween(180)),
                        exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.86f, animationSpec = tween(140))
                    ) {
                        PillButton(
                            text = s["btn_turn_off"],
                            containerColor = p.dangerBg,
                            contentColor = p.dangerFg,
                            onClick = onToggleFirewall
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))
                Column {
                    val title = when {
                        isApplying -> s["status_applying"]
                        isActive -> s["status_active"]
                        else -> s["status_idle"]
                    }
                    Text(
                        text = title,
                        color = heroFg,
                        fontSize = if (isMaterial) 28.sp else 25.sp,
                        fontWeight = if (isMaterial) FontWeight.Black else FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = s.fmt("hero_blocked_line", blockedSystemCount, blockedUserCount),
                        color = heroSubFg,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val tileRadius by animateDpAsState(targetValue = p.tileRadius, animationSpec = tween(220), label = "tileRadius")
        val tileBg by animateColorAsState(targetValue = p.cardBg, animationSpec = tween(220), label = "tileBg")
        val tileBorder by animateColorAsState(targetValue = p.cardBorder, animationSpec = tween(220), label = "tileBorder")
        val tileShape = RoundedCornerShape(tileRadius)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .bounceClickable(enabled = !isApplying, pressedScale = 0.96f, onClick = onToggleFirewall)
                    .clip(tileShape)
                    .background(tileBg)
                    .then(
                        if (tileBorder.alpha > 0f) Modifier.border(1.dp, tileBorder, tileShape)
                        else Modifier
                    )
                    .padding(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isActive) p.dangerBg else p.accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    ShieldSlashIcon(color = if (isActive) p.dangerFg else p.onAccentContainer, size = 19.dp)
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = if (isActive) s["tile_toggle_off"] else s["tile_toggle_on"],
                    color = p.textPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = s.fmt("tile_sys_blocked", blockedSystemCount),
                    color = p.textSecondary,
                    fontSize = 12.sp
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .bounceClickable(enabled = !isApplying, pressedScale = 0.96f, onClick = onSyncRules)
                    .clip(tileShape)
                    .background(tileBg)
                    .then(
                        if (tileBorder.alpha > 0f) Modifier.border(1.dp, tileBorder, tileShape)
                        else Modifier
                    )
                    .padding(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    SyncIcon(color = p.onSecondaryContainer, size = 18.dp)
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = s["tile_sync"],
                    color = p.textPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = s["tile_sync_sub"],
                    color = p.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        GroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = s["backend_card_title"],
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusPill(
                            text = backendStateText(status.state, s),
                            containerColor = if (status.isReady) p.accentContainer else p.dangerBg,
                            contentColor = if (status.isReady) p.onAccentContainer else p.dangerFg
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    val err = runtimeState as? FirewallRuntimeState.Error
                    val desc = when {
                        err != null -> if (err.detail.isNotEmpty()) s.fmt(err.messageKey, err.detail) else s[err.messageKey]
                        status.isReady -> s["backend_ready_desc"]
                        else -> s["backend_missing_desc"]
                    }
                    Text(
                        text = desc,
                        color = if (err != null) p.dangerFg else p.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                when {
                    settings.backend == FirewallBackend.SHIZUKU && status.state == BackendReadyState.SHIZUKU_NOT_RUNNING ->
                        PillButton(s["onb_btn_open_shizuku"], p.accentContainer, p.onAccentContainer, onOpenShizuku)
                    status.state == BackendReadyState.NEED_PERMISSION ->
                        PillButton(s["btn_authorize"], p.accent, p.onAccent, onRequestAuth)
                    else ->
                        PillButton(s["btn_guide"], p.elevatedBg, p.textPrimary, onOpenOnboarding)
                }
            }
        }

        SectionLabel(s["sec_overview"])
        GroupCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onGoSettings)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SummaryRow(s["label_mode"], modeName)
                SummaryRow(
                    s["label_sys_policy"],
                    if (settings.protectCriticalSystem) s["sys_policy_protect"] else s["sys_policy_strict"]
                )
                SummaryRow(
                    s["label_boot_auto"],
                    if (settings.autoStartOnBoot && settings.backend != FirewallBackend.VPN) s["status_on"] else s["status_off"]
                )
                val schedText = when {
                    enabledScheduleCount == 0 -> s["sched_summary_none"]
                    settings.firewallEnabled && activeScheduleCount > 0 ->
                        s.fmt("sched_summary_active", enabledScheduleCount, activeScheduleCount)
                    else -> s.fmt("sched_summary_on", enabledScheduleCount)
                }
                SummaryRow(s["label_schedules"], schedText)
            }
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onGoApps)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = s["page_apps"], color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(text = "›", color = p.accent, fontSize = 17.sp)
            }
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onGoSchedules)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = s["page_schedules"], color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(text = "›", color = p.accent, fontSize = 17.sp)
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = p.textSecondary, fontSize = 13.sp)
        Text(text = value, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
