package com.notonline.android.core

import com.notonline.android.model.ScheduleAction
import com.notonline.android.model.ScheduleRule
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// 定时规则计算与纯文本序列化（不依赖 Android 框架，方便单元测试）
object ScheduleEngine {

    // 星期位掩码：周一=0 .. 周日=6
    fun dayIndexFromCalendar(calendarDayOfWeek: Int): Int {
        return when (calendarDayOfWeek) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            Calendar.SUNDAY -> 6
            else -> 0
        }
    }

    fun hasDay(mask: Int, dayIndex: Int): Boolean {
        if (dayIndex !in 0..6) return false
        return (mask and (1 shl dayIndex)) != 0
    }

    fun isRuleValid(rule: ScheduleRule): Boolean {
        return rule.daysOfWeek != 0 &&
            rule.startMinute in 0..1439 &&
            rule.endMinute in 0..1439 &&
            rule.startMinute != rule.endMinute &&
            rule.targetRuleKeys.isNotEmpty()
    }

    fun isRuleActiveAt(
        rule: ScheduleRule,
        nowMillis: Long,
        tz: TimeZone = TimeZone.getDefault()
    ): Boolean {
        if (!rule.enabled || !isRuleValid(rule)) return false
        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }
        val dayIdx = dayIndexFromCalendar(cal.get(Calendar.DAY_OF_WEEK))
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (rule.startMinute < rule.endMinute) {
            hasDay(rule.daysOfWeek, dayIdx) && minuteOfDay in rule.startMinute until rule.endMinute
        } else {
            // 跨午夜时段：当天开始后，或前一天开始的凌晨部分
            (hasDay(rule.daysOfWeek, dayIdx) && minuteOfDay >= rule.startMinute) ||
                (hasDay(rule.daysOfWeek, (dayIdx + 6) % 7) && minuteOfDay < rule.endMinute)
        }
    }

    // 同一应用命中多条生效规则时，禁网优先于放行
    fun resolveScheduledOverride(
        ruleKey: String,
        rules: List<ScheduleRule>,
        nowMillis: Long,
        tz: TimeZone = TimeZone.getDefault()
    ): ScheduleAction? {
        var allowMatched = false
        for (rule in rules) {
            if (ruleKey !in rule.targetRuleKeys) continue
            if (!isRuleActiveAt(rule, nowMillis, tz)) continue
            if (rule.action == ScheduleAction.BLOCK) return ScheduleAction.BLOCK
            if (rule.action == ScheduleAction.ALLOW) allowMatched = true
        }
        return if (allowMatched) ScheduleAction.ALLOW else null
    }

    // 查找所有启用规则在 afterMillis 之后的下一个切换时间点
    fun findNextBoundaryMillis(
        rules: List<ScheduleRule>,
        afterMillis: Long,
        tz: TimeZone = TimeZone.getDefault()
    ): Long? {
        val validRules = rules.filter { it.enabled && isRuleValid(it) }
        if (validRules.isEmpty()) return null

        var earliest: Long? = null
        val cal = Calendar.getInstance(tz)
        for (rule in validRules) {
            for (dayOffset in 0..8) {
                cal.timeInMillis = afterMillis
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.add(Calendar.DAY_OF_YEAR, dayOffset)
                val dayIdx = dayIndexFromCalendar(cal.get(Calendar.DAY_OF_WEEK))

                if (hasDay(rule.daysOfWeek, dayIdx)) {
                    cal.set(Calendar.HOUR_OF_DAY, rule.startMinute / 60)
                    cal.set(Calendar.MINUTE, rule.startMinute % 60)
                    val startMs = cal.timeInMillis
                    if (startMs > afterMillis && (earliest == null || startMs < earliest)) {
                        earliest = startMs
                    }
                }

                val hasEndOnThisDay = if (rule.startMinute < rule.endMinute) {
                    hasDay(rule.daysOfWeek, dayIdx)
                } else {
                    hasDay(rule.daysOfWeek, (dayIdx + 6) % 7)
                }
                if (hasEndOnThisDay) {
                    cal.set(Calendar.HOUR_OF_DAY, rule.endMinute / 60)
                    cal.set(Calendar.MINUTE, rule.endMinute % 60)
                    val endMs = cal.timeInMillis
                    if (endMs > afterMillis && (earliest == null || endMs < earliest)) {
                        earliest = endMs
                    }
                }
            }
        }
        return earliest
    }

    // 处理系统提前触发（最多提前 30 秒）或延迟触发闹钟时的有效评估时间戳
    fun computeEffectiveTickMillis(nowMillis: Long, targetTimeMillis: Long): Long {
        if (targetTimeMillis <= 0L) return nowMillis
        if (targetTimeMillis in nowMillis..(nowMillis + 30_000L)) {
            return targetTimeMillis + 1_000L
        }
        if (nowMillis >= targetTimeMillis) {
            return maxOf(nowMillis, targetTimeMillis + 1_000L)
        }
        return nowMillis
    }

    // 判断自上次同步至当前时刻之间是否跨过了任一启用规则的切换边界
    fun hasBoundaryBetween(
        rules: List<ScheduleRule>,
        lastAppliedMillis: Long,
        nowMillis: Long,
        tz: TimeZone = TimeZone.getDefault()
    ): Boolean {
        if (lastAppliedMillis <= 0L || nowMillis <= lastAppliedMillis) return false
        val nextAfterLast = findNextBoundaryMillis(rules, lastAppliedMillis, tz) ?: return false
        return nextAfterLast <= nowMillis
    }

    fun formatMinute(minute: Int): String {
        val safe = minute.coerceIn(0, 1439)
        return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
    }

    // 应用选择弹窗的批量与滑动多选纯函数
    fun applySelectAll(selected: Set<String>, visibleKeys: Collection<String>): Set<String> {
        return selected + visibleKeys
    }

    fun applyDeselectAll(selected: Set<String>, visibleKeys: Collection<String>): Set<String> {
        val vis = visibleKeys.toSet()
        return if (selected.any { it in vis }) selected - vis else emptySet()
    }

    fun computeDragSelection(
        baseSelected: Set<String>,
        orderedKeys: List<String>,
        anchorIndex: Int,
        currentIndex: Int,
        selectMode: Boolean
    ): Set<String> {
        if (orderedKeys.isEmpty() || anchorIndex !in orderedKeys.indices || currentIndex !in orderedKeys.indices) {
            return baseSelected
        }
        val lo = minOf(anchorIndex, currentIndex)
        val hi = maxOf(anchorIndex, currentIndex)
        val range = orderedKeys.subList(lo, hi + 1)
        return if (selectMode) baseSelected + range else baseSelected - range
    }

    fun encodeRules(rules: List<ScheduleRule>): String {
        return rules.joinToString("\n") { rule ->
            val safeId = rule.id.replace("|", "_").replace("\n", "")
            val enabledFlag = if (rule.enabled) 1 else 0
            val encodedName = URLEncoder.encode(rule.name, "UTF-8")
            val keys = rule.targetRuleKeys
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.contains('|') && !it.contains(',') && !it.contains('\n') }
                .distinct()
                .sorted()
                .joinToString(",")
            "v1|$safeId|$enabledFlag|${rule.action.name}|${rule.startMinute}|${rule.endMinute}|${rule.daysOfWeek}|$encodedName|$keys"
        }
    }

    fun decodeRules(raw: String?): List<ScheduleRule> {
        if (raw.isNullOrBlank()) return emptyList()
        val result = ArrayList<ScheduleRule>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size != 9 || parts[0] != "v1") continue
            try {
                val id = parts[1].trim()
                if (id.isEmpty()) continue
                if (parts[2] != "0" && parts[2] != "1") continue
                val enabled = parts[2] == "1"
                val action = ScheduleAction.valueOf(parts[3])
                val startMinute = parts[4].toInt()
                val endMinute = parts[5].toInt()
                val daysMask = parts[6].toInt() and ScheduleRule.ALL_DAYS_MASK
                val name = URLDecoder.decode(parts[7], "UTF-8")
                val targets = if (parts[8].isBlank()) {
                    emptySet()
                } else {
                    parts[8].split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                }
                if (startMinute !in 0..1439 || endMinute !in 0..1439) continue
                result.add(
                    ScheduleRule(
                        id = id,
                        name = name,
                        enabled = enabled,
                        action = action,
                        startMinute = startMinute,
                        endMinute = endMinute,
                        daysOfWeek = daysMask,
                        targetRuleKeys = targets
                    )
                )
            } catch (_: Throwable) {
                // 忽略损坏的记录，避免影响其余规则读取
            }
        }
        return result
    }
}
