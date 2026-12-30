package com.notonline.android.ui

import android.app.TimePickerDialog
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.i18n.LocalStrings
import com.notonline.android.i18n.LocalizedStrings
import com.notonline.android.model.AppSettings
import com.notonline.android.model.FirewallBackend
import com.notonline.android.model.ScheduleAction
import com.notonline.android.model.ScheduleRule
import com.notonline.android.model.UidGroup
import com.notonline.android.theme.LocalPalette
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.abs

@Composable
fun SchedulesScreen(
    settings: AppSettings,
    groups: List<UidGroup>,
    nowMillis: Long,
    exactAlarmAllowed: Boolean,
    topPadding: Dp,
    bottomPadding: Dp,
    headerContent: @Composable () -> Unit,
    onAddRule: () -> Unit,
    onEditRule: (ScheduleRule) -> Unit,
    onToggleRule: (ScheduleRule, Boolean) -> Unit,
    onEnableFirewall: () -> Unit,
    onRequestExactAlarm: () -> Unit,
    onOpenVpnSettings: () -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current

    val labelMap = remember(groups) { groups.associateBy({ it.ruleKey }, { it.primaryLabel }) }
    val enabledCount = remember(settings.schedules) { settings.schedules.count { it.enabled } }
    val activeCount = remember(settings.schedules, settings.firewallEnabled, nowMillis) {
        if (!settings.firewallEnabled) 0
        else settings.schedules.count { ScheduleEngine.isRuleActiveAt(it, nowMillis) }
    }
    val nextSwitchMillis = remember(settings.schedules, settings.firewallEnabled, nowMillis) {
        if (!settings.firewallEnabled) null
        else ScheduleEngine.findNextBoundaryMillis(settings.schedules, nowMillis)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = topPadding,
            bottom = bottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "header") {
            Column(modifier = Modifier.fillMaxWidth()) {
                headerContent()
                Spacer(modifier = Modifier.height(6.dp))

                // 顶部状态概览与新建按钮
                GroupCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = s.fmt("sched_status_line", enabledCount, activeCount),
                                color = p.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            val sub = when {
                                nextSwitchMillis != null -> s.fmt("sched_next_switch", formatNextSwitch(nextSwitchMillis, nowMillis, s))
                                !settings.firewallEnabled && enabledCount > 0 -> s["sched_fw_off_hint"]
                                else -> s["sched_empty_desc"]
                            }
                            Text(
                                text = sub,
                                color = p.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        PillButton(
                            text = "+ ${s["sched_add"]}",
                            containerColor = p.accent,
                            contentColor = p.onAccent,
                            onClick = onAddRule
                        )
                    }
                }

                // 总开关未开启提示
                if (!settings.firewallEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    GroupCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s["sched_fw_off_hint"],
                                color = p.dangerFg,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            PillButton(
                                text = s["btn_turn_on"],
                                containerColor = p.dangerBg,
                                contentColor = p.dangerFg,
                                onClick = onEnableFirewall
                            )
                        }
                    }
                }

                // Android 12+ 精确闹钟权限提示
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !exactAlarmAllowed) {
                    Spacer(modifier = Modifier.height(10.dp))
                    GroupCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s["sched_exact_hint"],
                                color = p.textSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            PillButton(
                                text = s["btn_battery_allow"],
                                containerColor = p.elevatedBg,
                                contentColor = p.textPrimary,
                                onClick = onRequestExactAlarm
                            )
                        }
                    }
                }

                // VPN 模式下提醒锁定后台卡片，避免上滑清理触发系统强停
                if (settings.backend == FirewallBackend.VPN) {
                    Spacer(modifier = Modifier.height(10.dp))
                    GroupCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s["sched_vpn_lock_hint"],
                                color = p.dangerFg,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            PillButton(
                                text = s["sched_vpn_open_settings"],
                                containerColor = p.dangerBg,
                                contentColor = p.dangerFg,
                                onClick = onOpenVpnSettings
                            )
                        }
                    }
                }
            }
        }

        if (settings.schedules.isEmpty()) {
            item(key = "empty") {
                GroupCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 38.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(p.accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            ClockIcon(color = p.onAccentContainer, size = 22.dp, strokeWidth = 2.dp)
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = s["sched_empty_title"],
                            color = p.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = s["sched_empty_desc"],
                            color = p.textSecondary,
                            fontSize = 12.5.sp
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        PillButton(
                            text = "+ ${s["sched_add"]}",
                            containerColor = p.accentContainer,
                            contentColor = p.onAccentContainer,
                            onClick = onAddRule
                        )
                    }
                }
            }
        } else {
            items(items = settings.schedules, key = { it.id }) { rule ->
                val isActive = settings.firewallEnabled && ScheduleEngine.isRuleActiveAt(rule, nowMillis)
                ScheduleRuleCard(
                    rule = rule,
                    isActiveNow = isActive,
                    labelMap = labelMap,
                    onClick = { onEditRule(rule) },
                    onToggle = { enabled -> onToggleRule(rule, enabled) }
                )
            }
        }
    }
}

@Composable
private fun ScheduleRuleCard(
    rule: ScheduleRule,
    isActiveNow: Boolean,
    labelMap: Map<String, String>,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current
    val isBlock = rule.action == ScheduleAction.BLOCK
    val isOvernight = rule.startMinute > rule.endMinute

    GroupCard(modifier = Modifier.clickable(onClick = onClick)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "${ScheduleEngine.formatMinute(rule.startMinute)}–${ScheduleEngine.formatMinute(rule.endMinute)}",
                            color = if (rule.enabled) p.textPrimary else p.textMuted,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                        StatusPill(
                            text = if (isBlock) s["sched_action_block"] else s["sched_action_allow"],
                            containerColor = if (isBlock) p.dangerBg else p.accentContainer,
                            contentColor = if (isBlock) p.dangerFg else p.onAccentContainer
                        )
                        if (isActiveNow) {
                            StatusPill(
                                text = s["sched_active_now"],
                                containerColor = p.accent,
                                contentColor = p.onAccent
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    val titleLine = buildString {
                        if (rule.name.isNotBlank()) {
                            append(rule.name).append(" · ")
                        }
                        append(formatDaysSummary(rule.daysOfWeek, s))
                        if (isOvernight) {
                            append(" · ").append(s["sched_overnight"])
                        }
                    }
                    Text(
                        text = titleLine,
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = formatTargetsSummary(rule.targetRuleKeys, labelMap, s),
                        color = p.textMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                StyledSwitch(checked = rule.enabled, onCheckedChange = onToggle)
            }
        }
    }
}

@Composable
fun ScheduleEditorDialog(
    initialRule: ScheduleRule,
    isNewRule: Boolean,
    groups: List<UidGroup>,
    onDismiss: () -> Unit,
    onSave: (ScheduleRule) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val s = LocalStrings.current

    var name by remember(initialRule.id) { mutableStateOf(initialRule.name) }
    var action by remember(initialRule.id) { mutableStateOf(initialRule.action) }
    var startMinute by remember(initialRule.id) { mutableIntStateOf(initialRule.startMinute) }
    var endMinute by remember(initialRule.id) { mutableIntStateOf(initialRule.endMinute) }
    var daysMask by remember(initialRule.id) { mutableIntStateOf(initialRule.daysOfWeek) }
    var targetKeys by remember(initialRule.id) { mutableStateOf(initialRule.targetRuleKeys) }
    var showAppPicker by remember { mutableStateOf(false) }

    val labelMap = remember(groups) { groups.associateBy({ it.ruleKey }, { it.primaryLabel }) }
    val sameTime = startMinute == endMinute
    val canSave = !sameTime && daysMask != 0 && targetKeys.isNotEmpty()
    val dialogShape = RoundedCornerShape(p.cardRadius + 4.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .clip(dialogShape)
                .background(p.cardBg)
                .then(
                    if (p.cardBorder.alpha > 0f) Modifier.border(1.dp, p.cardBorder, dialogShape)
                    else Modifier
                )
                .padding(18.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (isNewRule) s["sched_editor_new"] else s["sched_editor_edit"],
                color = p.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )

            // 可选名称
            val inputShape = RoundedCornerShape(p.pillRadius)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(p.elevatedBg)
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                if (name.isEmpty()) {
                    Text(text = s["sched_name_hint"], color = p.textMuted, fontSize = 13.sp)
                }
                BasicTextField(
                    value = name,
                    onValueChange = { name = it.take(32) },
                    singleLine = true,
                    textStyle = TextStyle(color = p.textPrimary, fontSize = 13.5.sp),
                    cursorBrush = SolidColor(p.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 策略切换
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = s["sched_label_action"], color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                SegmentedChoice(
                    options = listOf(
                        ScheduleAction.BLOCK to s["sched_action_block"],
                        ScheduleAction.ALLOW to s["sched_action_allow"]
                    ),
                    selected = action,
                    onSelect = { action = it }
                )
            }

            // 时段选择
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = s["sched_label_time"], color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    if (startMinute > endMinute) {
                        StatusPill(s["sched_overnight"], p.secondaryContainer, p.onSecondaryContainer)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TimeBox(
                        label = s["sched_start"],
                        minute = startMinute,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, hour, minute -> startMinute = hour * 60 + minute },
                                startMinute / 60,
                                startMinute % 60,
                                true
                            ).show()
                        }
                    )
                    TimeBox(
                        label = s["sched_end"],
                        minute = endMinute,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, hour, minute -> endMinute = hour * 60 + minute },
                                endMinute / 60,
                                endMinute % 60,
                                true
                            ).show()
                        }
                    )
                }
                if (sameTime) {
                    Text(text = s["sched_same_time_err"], color = p.dangerFg, fontSize = 11.5.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PresetPill("23:00–07:00", startMinute == 23 * 60 && endMinute == 7 * 60, Modifier.weight(1f)) {
                        startMinute = 23 * 60
                        endMinute = 7 * 60
                    }
                    PresetPill("00:00–06:00", startMinute == 0 && endMinute == 6 * 60, Modifier.weight(1f)) {
                        startMinute = 0
                        endMinute = 6 * 60
                    }
                    PresetPill("09:00–18:00", startMinute == 9 * 60 && endMinute == 18 * 60, Modifier.weight(1f)) {
                        startMinute = 9 * 60
                        endMinute = 18 * 60
                    }
                }
            }

            // 重复星期
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = s["sched_label_days"], color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PresetPill(s["sched_days_every"], daysMask == ScheduleRule.ALL_DAYS_MASK, Modifier.weight(1f)) {
                        daysMask = ScheduleRule.ALL_DAYS_MASK
                    }
                    PresetPill(s["sched_days_work"], daysMask == ScheduleRule.WEEKDAYS_MASK, Modifier.weight(1f)) {
                        daysMask = ScheduleRule.WEEKDAYS_MASK
                    }
                    PresetPill(s["sched_days_weekend"], daysMask == ScheduleRule.WEEKENDS_MASK, Modifier.weight(1f)) {
                        daysMask = ScheduleRule.WEEKENDS_MASK
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    for (dayIdx in 0..6) {
                        val bit = 1 shl dayIdx
                        val selected = (daysMask and bit) != 0
                        val bg by animateColorAsState(if (selected) p.accent else p.elevatedBg, tween(160), label = "dayBg")
                        val fg by animateColorAsState(if (selected) p.onAccent else p.textSecondary, tween(160), label = "dayFg")
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .bounceClickable(pressedScale = 0.92f) {
                                    daysMask = daysMask xor bit
                                }
                                .clip(RoundedCornerShape(10.dp))
                                .background(bg)
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = s["sched_day_${dayIdx + 1}"],
                                color = fg,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 目标应用
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = s["sched_label_apps"], color = p.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClickable(pressedScale = 0.98f) { showAppPicker = true }
                        .clip(RoundedCornerShape(p.pillRadius))
                        .background(p.elevatedBg)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s.fmt("sched_pick_apps", targetKeys.size),
                            color = p.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (targetKeys.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = formatTargetsSummary(targetKeys, labelMap, s),
                                color = p.textMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(text = "›", color = p.textMuted, fontSize = 18.sp)
                }
            }

            // 底部按钮
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isNewRule && onDelete != null) {
                    PillButton(
                        text = s["btn_delete"],
                        containerColor = p.dangerBg,
                        contentColor = p.dangerFg,
                        onClick = onDelete
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                PillButton(
                    text = s["btn_cancel"],
                    containerColor = p.elevatedBg,
                    contentColor = p.textPrimary,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(8.dp))
                PillButton(
                    text = s["btn_save"],
                    containerColor = p.accent,
                    contentColor = p.onAccent,
                    enabled = canSave,
                    onClick = {
                        onSave(
                            initialRule.copy(
                                name = name.trim(),
                                action = action,
                                startMinute = startMinute,
                                endMinute = endMinute,
                                daysOfWeek = daysMask,
                                targetRuleKeys = targetKeys
                            )
                        )
                    }
                )
            }
        }
    }

    if (showAppPicker) {
        ScheduleAppPickerDialog(
            groups = groups,
            initialSelected = targetKeys,
            onDismiss = { showAppPicker = false },
            onConfirm = { picked ->
                targetKeys = picked
                showAppPicker = false
            }
        )
    }
}

@Composable
private fun ScheduleAppPickerDialog(
    groups: List<UidGroup>,
    initialSelected: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current

    var appTab by remember { mutableIntStateOf(1) } // 默认先展示用户应用，更符合常见定时断网场景
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(initialSelected) }

    val selectable = remember(groups) { groups.filter { !it.isSelfOrShizuku } }
    val filtered = remember(selectable, appTab, query) {
        val wantSystem = (appTab == 0)
        val q = query.trim().lowercase()
        selectable.filter { group ->
            group.isSystem == wantSystem && (
                q.isEmpty() ||
                    group.primaryLabel.lowercase().contains(q) ||
                    group.uid.toString().contains(q) ||
                    group.packages.any { it.packageName.lowercase().contains(q) || it.label.lowercase().contains(q) }
                )
        }
    }

    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var isDragging by remember { mutableStateOf(false) }
    var autoScrollSpeed by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(-1f) }
    var anchorIndex by remember { mutableIntStateOf(-1) }
    var lastHoverIndex by remember { mutableIntStateOf(-1) }
    var dragSelectMode by remember { mutableStateOf(true) }
    var baseSelected by remember { mutableStateOf<Set<String>>(emptySet()) }

    val currentFiltered by rememberUpdatedState(filtered)
    val currentSelected by rememberUpdatedState(selected)

    // 根据手指在列表内的 Y 坐标命中对应应用项
    fun hitIndexAt(y: Float): Int? {
        val list = currentFiltered
        if (list.isEmpty()) return null
        val info = listState.layoutInfo
        val items = info.visibleItemsInfo
        if (items.isEmpty()) return null
        if (y <= info.viewportStartOffset) return items.first().index.coerceIn(0, list.lastIndex)
        if (y >= info.viewportEndOffset) return items.last().index.coerceIn(0, list.lastIndex)
        val exact = items.firstOrNull { y.toInt() in it.offset..(it.offset + it.size) }
        if (exact != null) return exact.index.coerceIn(0, list.lastIndex)
        val nearest = items.minByOrNull { abs(y - (it.offset + it.size / 2f)) } ?: return null
        return if (abs(y - (nearest.offset + nearest.size / 2f)) <= nearest.size) {
            nearest.index.coerceIn(0, list.lastIndex)
        } else null
    }

    fun updateDragAt(y: Float) {
        val list = currentFiltered
        val idx = hitIndexAt(y) ?: return
        if (idx != lastHoverIndex && anchorIndex in list.indices) {
            lastHoverIndex = idx
            selected = ScheduleEngine.computeDragSelection(
                baseSelected = baseSelected,
                orderedKeys = list.map { it.ruleKey },
                anchorIndex = anchorIndex,
                currentIndex = idx,
                selectMode = dragSelectMode
            )
        }
    }

    LaunchedEffect(appTab, query) {
        isDragging = false
        autoScrollSpeed = 0f
        anchorIndex = -1
        lastHoverIndex = -1
        dragPointerY = -1f
    }

    // 拖到列表顶部或底部边缘时自动滚动并连续更新选中范围
    LaunchedEffect(isDragging) {
        while (isDragging) {
            val step = autoScrollSpeed
            if (step != 0f) {
                val consumed = listState.scrollBy(step)
                if (consumed != 0f && dragPointerY >= 0f) {
                    updateDragAt(dragPointerY)
                }
            }
            delay(16L)
        }
    }

    val canSelectAll = filtered.isNotEmpty() && filtered.any { it.ruleKey !in selected }
    val canDeselectAll = selected.isNotEmpty()

    val dialogShape = RoundedCornerShape(p.cardRadius + 4.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .padding(horizontal = 20.dp, vertical = 28.dp)
                .clip(dialogShape)
                .background(p.cardBg)
                .then(
                    if (p.cardBorder.alpha > 0f) Modifier.border(1.dp, p.cardBorder, dialogShape)
                    else Modifier
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = s["sched_picker_title"],
                    color = p.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                StatusPill(
                    text = "${selected.size}",
                    containerColor = p.accentContainer,
                    contentColor = p.onAccentContainer
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(p.pillRadius))
                    .background(p.elevatedBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchIcon(color = p.textMuted, size = 15.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(text = s["search_hint"], color = p.textMuted, fontSize = 13.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = p.textPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(p.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            SegmentedChoice(
                options = listOf(
                    0 to s.fmt("tab_system", selectable.count { it.isSystem }),
                    1 to s.fmt("tab_user", selectable.count { !it.isSystem })
                ),
                selected = appTab,
                onSelect = { appTab = it }
            )

            // 提示与批量操作栏（全选 / 全不选）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = s["sched_drag_hint"],
                    color = p.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                PickerActionPill(
                    text = s["btn_select_all"],
                    containerColor = p.accentContainer,
                    contentColor = p.onAccentContainer,
                    enabled = canSelectAll,
                    onClick = {
                        selected = ScheduleEngine.applySelectAll(selected, filtered.map { it.ruleKey })
                    }
                )
                PickerActionPill(
                    text = s["btn_deselect_all"],
                    containerColor = p.elevatedBg,
                    contentColor = p.textPrimary,
                    enabled = canDeselectAll,
                    onClick = {
                        selected = ScheduleEngine.applyDeselectAll(selected, filtered.map { it.ruleKey })
                    }
                )
            }

            LazyColumn(
                state = listState,
                userScrollEnabled = !isDragging,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .pointerInput(appTab, query) {
                        val edgeZonePx = with(density) { 56.dp.toPx() }
                        val maxStepPx = with(density) { 18.dp.toPx() }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            val list = currentFiltered
                            val startIdx = hitIndexAt(longPress.position.y) ?: return@awaitEachGesture
                            if (startIdx !in list.indices) return@awaitEachGesture

                            baseSelected = currentSelected
                            anchorIndex = startIdx
                            lastHoverIndex = startIdx
                            dragSelectMode = list[startIdx].ruleKey !in currentSelected
                            dragPointerY = longPress.position.y
                            autoScrollSpeed = 0f
                            isDragging = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selected = ScheduleEngine.computeDragSelection(
                                baseSelected = baseSelected,
                                orderedKeys = list.map { it.ruleKey },
                                anchorIndex = startIdx,
                                currentIndex = startIdx,
                                selectMode = dragSelectMode
                            )

                            try {
                                while (true) {
                                    // 在 Initial 阶段拦截拖拽和抬起，避免滚动抢占或最后一项被 clickable 误反转
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == longPress.id } ?: break
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    change.consume()
                                    val y = change.position.y
                                    dragPointerY = y
                                    updateDragAt(y)

                                    val vpStart = listState.layoutInfo.viewportStartOffset.toFloat()
                                    val vpEnd = listState.layoutInfo.viewportEndOffset.toFloat()
                                    autoScrollSpeed = when {
                                        y < vpStart + edgeZonePx -> {
                                            val ratio = ((vpStart + edgeZonePx - y) / edgeZonePx).coerceIn(0f, 1f)
                                            -maxStepPx * ratio
                                        }
                                        y > vpEnd - edgeZonePx -> {
                                            val ratio = ((y - (vpEnd - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
                                            maxStepPx * ratio
                                        }
                                        else -> 0f
                                    }
                                }
                            } finally {
                                isDragging = false
                                autoScrollSpeed = 0f
                                anchorIndex = -1
                                lastHoverIndex = -1
                                dragPointerY = -1f
                            }
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = s["apps_empty"], color = p.textMuted, fontSize = 13.sp)
                        }
                    }
                } else {
                    items(items = filtered, key = { it.ruleKey }) { group ->
                        val isPicked = group.ruleKey in selected
                        val rowBg by animateColorAsState(
                            targetValue = if (isPicked) p.accentContainer.copy(alpha = 0.65f) else p.elevatedBg,
                            animationSpec = tween(150),
                            label = "pickBg"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(rowBg)
                                .clickable {
                                    selected = if (isPicked) selected - group.ruleKey else selected + group.ruleKey
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIconImage(
                                packageName = group.primaryPackage,
                                apkPath = group.primaryApkPath,
                                size = 32.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.primaryLabel,
                                    color = p.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${group.primaryPackage} · ${group.uid}",
                                    color = p.textMuted,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusPill(
                                text = if (isPicked) "✓" else "+",
                                containerColor = if (isPicked) p.accent else p.cardBg,
                                contentColor = if (isPicked) p.onAccent else p.textSecondary
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                PillButton(s["btn_cancel"], p.elevatedBg, p.textPrimary, onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                PillButton(s["btn_done"], p.accent, p.onAccent, onClick = { onConfirm(selected) })
            }
        }
    }
}

@Composable
private fun PickerActionPill(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (enabled) containerColor else containerColor.copy(alpha = 0.45f),
        animationSpec = tween(150),
        label = "pickerActBg"
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) contentColor else contentColor.copy(alpha = 0.55f),
        animationSpec = tween(150),
        label = "pickerActFg"
    )
    Box(
        modifier = Modifier
            .bounceClickable(enabled = enabled, pressedScale = 0.94f, onClick = onClick)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun TimeBox(
    label: String,
    minute: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    Column(
        modifier = modifier
            .bounceClickable(pressedScale = 0.96f, onClick = onClick)
            .clip(RoundedCornerShape(12.dp))
            .background(p.elevatedBg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = label, color = p.textMuted, fontSize = 11.sp)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = ScheduleEngine.formatMinute(minute),
            color = p.textPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun PresetPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    val bg by animateColorAsState(if (selected) p.accentContainer else p.elevatedBg, tween(150), label = "presetBg")
    val fg by animateColorAsState(if (selected) p.onAccentContainer else p.textSecondary, tween(150), label = "presetFg")
    Box(
        modifier = modifier
            .bounceClickable(pressedScale = 0.95f, onClick = onClick)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatDaysSummary(mask: Int, s: LocalizedStrings): String {
    return when (mask and ScheduleRule.ALL_DAYS_MASK) {
        ScheduleRule.ALL_DAYS_MASK -> s["sched_days_every"]
        ScheduleRule.WEEKDAYS_MASK -> s["sched_days_work"]
        ScheduleRule.WEEKENDS_MASK -> s["sched_days_weekend"]
        else -> {
            val sep = if (com.notonline.android.i18n.AppStrings.isEnglish(s.language)) ", " else "、"
            val parts = (0..6).filter { ScheduleEngine.hasDay(mask, it) }.map { s["sched_day_full_${it + 1}"] }
            parts.joinToString(sep)
        }
    }
}

private fun formatTargetsSummary(
    keys: Set<String>,
    labelMap: Map<String, String>,
    s: LocalizedStrings
): String {
    if (keys.isEmpty()) return "-"
    val firstKey = keys.sorted().first()
    val firstLabel = labelMap[firstKey] ?: firstKey
    return if (keys.size == 1) {
        firstLabel
    } else {
        s.fmt("sched_apps_more", firstLabel, keys.size)
    }
}

private fun formatNextSwitch(targetMillis: Long, nowMillis: Long, s: LocalizedStrings): String {
    val targetCal = Calendar.getInstance().apply { timeInMillis = targetMillis }
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val timeStr = ScheduleEngine.formatMinute(
        targetCal.get(Calendar.HOUR_OF_DAY) * 60 + targetCal.get(Calendar.MINUTE)
    )
    val sameDay = targetCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
        targetCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "${s["sched_today"]} $timeStr"

    val tomorrowCal = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
    val isTomorrow = targetCal.get(Calendar.YEAR) == tomorrowCal.get(Calendar.YEAR) &&
        targetCal.get(Calendar.DAY_OF_YEAR) == tomorrowCal.get(Calendar.DAY_OF_YEAR)
    if (isTomorrow) return "${s["sched_tomorrow"]} $timeStr"

    val dayIdx = ScheduleEngine.dayIndexFromCalendar(targetCal.get(Calendar.DAY_OF_WEEK))
    return "${s["sched_day_full_${dayIdx + 1}"]} $timeStr"
}
