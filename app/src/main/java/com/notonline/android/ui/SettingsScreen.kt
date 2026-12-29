package com.notonline.android.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notonline.android.i18n.LocalStrings
import com.notonline.android.model.AccentOption
import com.notonline.android.model.AppLanguage
import com.notonline.android.model.AppSettings
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.ThemeColorMode
import com.notonline.android.model.UiStyle
import com.notonline.android.theme.LocalPalette
import com.notonline.android.theme.parseHex

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onResetSystemWhitelist: () -> Unit,
    onAllowAllUserApps: () -> Unit,
    batteryOptIgnored: Boolean,
    onRequestBatteryOpt: () -> Unit,
    exactAlarmAllowed: Boolean,
    onRequestExactAlarm: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    qsTileAdded: Boolean,
    onAddQuickTile: () -> Unit,
    launcherIconHidden: Boolean,
    onToggleHideIcon: (Boolean) -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenChannel: () -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current

    Column(modifier = Modifier.fillMaxWidth()) {
        // 拦截与策略
        SectionLabel(s["sec_control"])
        GroupCard {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = s["label_mode"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(10.dp))
                SegmentedChoice(
                    options = listOf(
                        FirewallBackend.ROOT to "Root",
                        FirewallBackend.SHIZUKU to "Shizuku",
                        FirewallBackend.VPN to s["onb_vpn"]
                    ),
                    selected = settings.backend,
                    onSelect = { backend -> onUpdate { it.copy(backend = backend) } }
                )
            }
            CardDivider()
            SwitchSettingRow(
                title = s["label_protect_critical"],
                subtitle = s["desc_protect_critical"],
                checked = settings.protectCriticalSystem,
                onCheckedChange = { v -> onUpdate { it.copy(protectCriticalSystem = v) } }
            )
            CardDivider()
            SwitchSettingRow(
                title = s["label_auto_boot"],
                subtitle = s["desc_auto_boot"],
                checked = settings.autoStartOnBoot,
                onCheckedChange = { v -> onUpdate { it.copy(autoStartOnBoot = v) } }
            )
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = s["label_battery_opt"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                CardDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = s["label_exact_alarm"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(text = s["desc_exact_alarm"], color = p.textSecondary, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    PillButton(
                        text = if (exactAlarmAllowed) s["btn_battery_ok"] else s["btn_battery_allow"],
                        containerColor = if (exactAlarmAllowed) p.accentContainer else p.elevatedBg,
                        contentColor = if (exactAlarmAllowed) p.onAccentContainer else p.textPrimary,
                        onClick = onRequestExactAlarm,
                        enabled = !exactAlarmAllowed
                    )
                }
            }
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenVpnSettings)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = s["label_vpn_sys"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = s["desc_vpn_sys"], color = p.textSecondary, fontSize = 12.sp)
                }
                Text(text = "›", color = p.textMuted, fontSize = 18.sp)
            }
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = s["qs_tile_title"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = s["qs_tile_desc"], color = p.textSecondary, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.width(10.dp))
                PillButton(
                    text = if (qsTileAdded) s["qs_tile_btn_added"] else s["qs_tile_btn_add"],
                    containerColor = if (qsTileAdded) p.accentContainer else p.elevatedBg,
                    contentColor = if (qsTileAdded) p.onAccentContainer else p.textPrimary,
                    onClick = onAddQuickTile
                )
            }
            CardDivider()
            SwitchSettingRow(
                title = s["label_hide_icon"],
                subtitle = s["desc_hide_icon"],
                checked = launcherIconHidden,
                onCheckedChange = onToggleHideIcon
            )
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenOnboarding)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = s["label_reopen_guide"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = s["reopen_guide_desc"], color = p.textSecondary, fontSize = 12.sp)
                }
                Text(text = "›", color = p.textMuted, fontSize = 18.sp)
            }
        }

        // 规则管理
        SectionLabel(s["sec_rules"])
        GroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = s["label_reset_sys"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = s["desc_reset_sys"], color = p.textSecondary, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.width(10.dp))
                PillButton(s["btn_reset"], p.elevatedBg, p.textPrimary, onResetSystemWhitelist)
            }
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = s["label_allow_all_user"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = s["desc_allow_all_user"], color = p.textSecondary, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.width(10.dp))
                PillButton(s["btn_clear"], p.elevatedBg, p.textPrimary, onAllowAllUserApps)
            }
        }

        // 外观与语言
        SectionLabel(s["sec_appearance"])
        GroupCard {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = s["label_ui_style"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(10.dp))
                SegmentedChoice(
                    options = listOf(
                        UiStyle.MIUIX to "Miuix",
                        UiStyle.MATERIAL to "Material"
                    ),
                    selected = settings.uiStyle,
                    onSelect = { st -> onUpdate { it.copy(uiStyle = st) } }
                )
            }
            CardDivider()
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = s["label_color_mode"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(10.dp))
                SegmentedChoice(
                    options = listOf(
                        ThemeColorMode.SYSTEM to s["color_system"],
                        ThemeColorMode.LIGHT to s["color_light"],
                        ThemeColorMode.DARK to s["color_dark"],
                        ThemeColorMode.PURE_BLACK to s["color_black"]
                    ),
                    selected = settings.colorMode,
                    onSelect = { m -> onUpdate { it.copy(colorMode = m) } }
                )
            }
            CardDivider()
            Column(modifier = Modifier.padding(16.dp)) {
                val activeOption = AccentOption.presets.firstOrNull {
                    it.hex.equals(settings.accentHex, ignoreCase = true)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = s["label_accent"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (activeOption != null) s[activeOption.nameKey] else settings.accentHex,
                        color = p.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AccentOption.presets.forEach { opt ->
                        val selected = opt.hex.equals(settings.accentHex, ignoreCase = true)
                        val ringColor by animateColorAsState(
                            targetValue = if (selected) p.accent else Color.Transparent,
                            animationSpec = tween(200),
                            label = "accentRing"
                        )
                        val dotSize by animateDpAsState(
                            targetValue = if (selected) 20.dp else 24.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "accentDot"
                        )
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .bounceClickable(pressedScale = 0.90f) { onUpdate { it.copy(accentHex = opt.hex) } }
                                .clip(CircleShape)
                                .border(width = 2.dp, color = ringColor, shape = CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotSize)
                                    .clip(CircleShape)
                                    .background(parseHex(opt.hex))
                            )
                        }
                    }
                }
            }
            CardDivider()
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = s["label_language"], color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(10.dp))
                SegmentedChoice(
                    options = listOf(
                        AppLanguage.SYSTEM to s["lang_system"],
                        AppLanguage.ZH_CN to s["lang_zh"],
                        AppLanguage.EN_US to s["lang_en"]
                    ),
                    selected = settings.language,
                    onSelect = { lang -> onUpdate { it.copy(language = lang) } }
                )
            }
        }

        // 关于
        SectionLabel(s["sec_about"])
        GroupCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "NotOnline", color = p.textPrimary, fontSize = 14.sp)
                Text(text = s["about_version"], color = p.textSecondary, fontSize = 13.sp)
            }
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenChannel)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = s["label_channel"], color = p.textPrimary, fontSize = 14.sp)
                Text(
                    text = "@CockroachPoison ›",
                    color = p.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
