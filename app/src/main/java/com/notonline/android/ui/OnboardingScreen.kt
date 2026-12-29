package com.notonline.android.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notonline.android.i18n.LocalStrings
import com.notonline.android.i18n.LocalizedStrings
import com.notonline.android.model.AppSettings
import com.notonline.android.model.BackendReadyState
import com.notonline.android.model.BackendStatus
import com.notonline.android.model.FirewallBackend
import com.notonline.android.theme.LocalPalette

@Composable
fun OnboardingScreen(
    settings: AppSettings,
    status: BackendStatus,
    notificationsGranted: Boolean,
    batteryOptIgnored: Boolean,
    qsTileAdded: Boolean,
    onSelectBackend: (FirewallBackend) -> Unit,
    onRequestRoot: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onRequestVpn: () -> Unit,
    onRefresh: () -> Unit,
    onRequestNotify: () -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onAddQuickTile: () -> Unit,
    onFinish: () -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current
    val topPad = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.pageBg)
            .verticalScroll(rememberScrollState())
            .padding(
                start = 20.dp,
                end = 20.dp,
                top = topPad + 28.dp,
                bottom = bottomPad + 24.dp
            )
    ) {
        val badgeBg by animateColorAsState(p.accentContainer, animationSpec = tween(220), label = "onbBadgeBg")
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            ShieldSlashIcon(color = p.onAccentContainer, size = 28.dp)
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(text = s["onb_title"], color = p.textPrimary, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = s["onb_subtitle"], color = p.textSecondary, fontSize = 14.sp)

        Spacer(modifier = Modifier.height(14.dp))
        SectionLabel(s["onb_choose_mode"])
        GroupCard {
            Box(modifier = Modifier.padding(14.dp)) {
                SegmentedChoice(
                    options = listOf(
                        FirewallBackend.ROOT to s["onb_root_rec"],
                        FirewallBackend.SHIZUKU to s["onb_shizuku"],
                        FirewallBackend.VPN to s["onb_vpn"]
                    ),
                    selected = settings.backend,
                    onSelect = onSelectBackend
                )
            }
        }

        SectionLabel(s["onb_auth_status"])
        GroupCard {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = backendDisplayName(settings.backend, s),
                        color = p.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    StatusPill(
                        text = backendStateText(status.state, s),
                        containerColor = if (status.isReady) p.accentContainer else p.dangerBg,
                        contentColor = if (status.isReady) p.onAccentContainer else p.dangerFg
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                val hint = when (settings.backend) {
                    FirewallBackend.ROOT -> s["onb_root_hint"]
                    FirewallBackend.SHIZUKU -> s["onb_shizuku_steps"]
                    FirewallBackend.VPN -> s["onb_vpn_hint"]
                }
                Text(text = hint, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)

                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (settings.backend) {
                        FirewallBackend.ROOT -> {
                            if (!status.isReady) {
                                PillButton(s["onb_btn_grant_root"], p.accent, p.onAccent, onRequestRoot)
                            }
                        }
                        FirewallBackend.SHIZUKU -> {
                            when (status.state) {
                                BackendReadyState.SHIZUKU_NOT_RUNNING ->
                                    PillButton(s["onb_btn_open_shizuku"], p.accent, p.onAccent, onOpenShizuku)
                                BackendReadyState.NEED_PERMISSION ->
                                    PillButton(s["onb_btn_grant_shizuku"], p.accent, p.onAccent, onRequestShizuku)
                                else -> {}
                            }
                        }
                        FirewallBackend.VPN -> {
                            if (!status.isReady) {
                                PillButton(s["onb_btn_grant_vpn"], p.accent, p.onAccent, onRequestVpn)
                            }
                        }
                    }
                    PillButton(s["onb_btn_refresh"], p.elevatedBg, p.textPrimary, onRefresh)
                }
            }
        }

        SectionLabel(s["onb_notify_title"])
        GroupCard {
            Column(modifier = Modifier.padding(16.dp)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = s["onb_notify_desc"],
                            color = p.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        PillButton(
                            text = if (notificationsGranted) s["onb_btn_notify_ok"] else s["onb_btn_allow_notify"],
                            containerColor = if (notificationsGranted) p.accentContainer else p.elevatedBg,
                            contentColor = if (notificationsGranted) p.onAccentContainer else p.textPrimary,
                            onClick = onRequestNotify,
                            enabled = !notificationsGranted
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(p.divider))
                    Spacer(modifier = Modifier.height(12.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s["label_battery_opt"],
                            color = p.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(text = s["desc_battery_opt"], color = p.textSecondary, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    PillButton(
                        text = if (batteryOptIgnored) s["btn_battery_ok"] else s["btn_battery_allow"],
                        containerColor = if (batteryOptIgnored) p.accentContainer else p.elevatedBg,
                        contentColor = if (batteryOptIgnored) p.onAccentContainer else p.textPrimary,
                        onClick = onRequestBatteryOpt,
                        enabled = !batteryOptIgnored
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(p.divider))
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s["qs_tile_title"],
                            color = p.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(text = s["qs_tile_desc"], color = p.textSecondary, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    PillButton(
                        text = if (qsTileAdded) s["qs_tile_btn_added"] else s["qs_tile_btn_add"],
                        containerColor = if (qsTileAdded) p.accentContainer else p.elevatedBg,
                        contentColor = if (qsTileAdded) p.onAccentContainer else p.textPrimary,
                        onClick = onAddQuickTile,
                        enabled = !qsTileAdded
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(26.dp))
        val ctaBg by animateColorAsState(if (status.isReady) p.accent else p.accentContainer, animationSpec = tween(220), label = "ctaBg")
        val ctaFg by animateColorAsState(if (status.isReady) p.onAccent else p.onAccentContainer, animationSpec = tween(220), label = "ctaFg")
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .bounceClickable(pressedScale = 0.97f, onClick = onFinish)
                .clip(RoundedCornerShape(p.pillRadius))
                .background(ctaBg)
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = s["onb_btn_start"], color = ctaFg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }

        if (!status.isReady) {
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(p.pillRadius))
                    .clickable(onClick = onFinish)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(text = s["onb_btn_skip"], color = p.textMuted, fontSize = 13.sp)
            }
        }
    }
}

fun backendDisplayName(backend: FirewallBackend, s: LocalizedStrings): String = when (backend) {
    FirewallBackend.ROOT -> "Root"
    FirewallBackend.SHIZUKU -> "Shizuku"
    FirewallBackend.VPN -> s["onb_vpn"]
}

fun backendStateText(state: BackendReadyState, s: LocalizedStrings): String = when (state) {
    BackendReadyState.READY -> s["status_ready"]
    BackendReadyState.NEED_PERMISSION -> s["status_need_perm"]
    BackendReadyState.SHIZUKU_NOT_RUNNING -> s["status_shizuku_stopped"]
    BackendReadyState.SHIZUKU_NOT_INSTALLED -> s["status_shizuku_missing"]
    BackendReadyState.SHIZUKU_UNSUPPORTED -> s["status_shizuku_unsupported"]
    BackendReadyState.ROOT_NOT_FOUND -> s["status_root_missing"]
}
