package com.notonline.android.ui

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notonline.android.core.FirewallPolicy
import com.notonline.android.core.ScheduleEngine
import com.notonline.android.i18n.LocalStrings
import com.notonline.android.model.AppSettings
import com.notonline.android.model.ScheduleAction
import com.notonline.android.model.UidGroup
import com.notonline.android.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class AppStatusFilter { ALL, BLOCKED, ALLOWED }

@Composable
fun AppsScreen(
    groups: List<UidGroup>,
    loading: Boolean,
    settings: AppSettings,
    nowMillis: Long,
    topPadding: Dp,
    bottomPadding: Dp,
    headerContent: @Composable () -> Unit,
    onToggleGroupAllow: (UidGroup, Boolean) -> Unit,
    onQuickScheduleGroup: (UidGroup) -> Unit,
    onToggleOnlyInternet: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current

    var appTab by remember { mutableIntStateOf(0) } // 0 = 系统应用, 1 = 用户应用
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf(AppStatusFilter.ALL) }
    val expandedKeys = remember { mutableStateMapOf<String, Boolean>() }

    val baseList = remember(groups, settings.onlyInternetApps) {
        if (settings.onlyInternetApps) groups.filter { it.requestsInternet } else groups
    }
    val systemCount = remember(baseList) { baseList.count { it.isSystem } }
    val userCount = remember(baseList) { baseList.count { !it.isSystem } }

    val filtered = remember(baseList, appTab, query, statusFilter, settings, nowMillis) {
        val wantSystem = (appTab == 0)
        val q = query.trim().lowercase()
        baseList.asSequence()
            .filter { it.isSystem == wantSystem }
            .filter { group ->
                when (statusFilter) {
                    AppStatusFilter.ALL -> true
                    AppStatusFilter.BLOCKED -> FirewallPolicy.isGroupBlocked(group, settings, nowMillis)
                    AppStatusFilter.ALLOWED -> !FirewallPolicy.isGroupBlocked(group, settings, nowMillis)
                }
            }
            .filter { group ->
                if (q.isEmpty()) true
                else group.primaryLabel.lowercase().contains(q) ||
                    group.uid.toString().contains(q) ||
                    group.packages.any {
                        it.packageName.lowercase().contains(q) || it.label.lowercase().contains(q)
                    }
            }
            .toList()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = topPadding,
            bottom = bottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "header") {
            Column(modifier = Modifier.fillMaxWidth()) {
                headerContent()
                Spacer(modifier = Modifier.height(6.dp))

                // 搜索栏
                val searchShape = RoundedCornerShape(p.pillRadius)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(searchShape)
                        .background(p.cardBg)
                        .then(
                            if (p.cardBorder.alpha > 0f) Modifier.border(1.dp, p.cardBorder, searchShape)
                            else Modifier
                        )
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SearchIcon(color = p.textMuted, size = 16.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(text = s["search_hint"], color = p.textMuted, fontSize = 13.5.sp)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = p.textPrimary, fontSize = 13.5.sp),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        Text(
                            text = "×",
                            color = p.textSecondary,
                            fontSize = 16.sp,
                            modifier = Modifier
                                .clickable { query = "" }
                                .padding(horizontal = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 系统 / 用户切换
                SegmentedChoice(
                    options = listOf(
                        0 to s.fmt("tab_system", systemCount),
                        1 to s.fmt("tab_user", userCount)
                    ),
                    selected = appTab,
                    onSelect = { appTab = it }
                )

                Spacer(modifier = Modifier.height(8.dp))

                // 状态筛选 + 仅联网
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(s["filter_all"], statusFilter == AppStatusFilter.ALL) { statusFilter = AppStatusFilter.ALL }
                    FilterChip(s["filter_blocked"], statusFilter == AppStatusFilter.BLOCKED) { statusFilter = AppStatusFilter.BLOCKED }
                    FilterChip(s["filter_allowed"], statusFilter == AppStatusFilter.ALLOWED) { statusFilter = AppStatusFilter.ALLOWED }
                    Spacer(modifier = Modifier.weight(1f))
                    FilterChip(s["filter_net_only"], settings.onlyInternetApps) {
                        onToggleOnlyInternet(!settings.onlyInternetApps)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
            }
        }

        if (loading) {
            item(key = "loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = s["apps_loading"], color = p.textSecondary, fontSize = 13.5.sp)
                }
            }
        } else if (filtered.isEmpty()) {
            item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = s["apps_empty"], color = p.textMuted, fontSize = 13.5.sp)
                }
            }
        } else {
            items(items = filtered, key = { it.ruleKey }) { group ->
                val baseBlocked = FirewallPolicy.isGroupBaseBlocked(group, settings)
                val schedOverride = ScheduleEngine.resolveScheduledOverride(group.ruleKey, settings.schedules, nowMillis)
                val hasSchedule = settings.schedules.any { it.enabled && group.ruleKey in it.targetRuleKeys }
                val expanded = expandedKeys[group.ruleKey] == true
                val canExpand = group.packages.size > 1
                AppGroupRow(
                    group = group,
                    baseBlocked = baseBlocked,
                    scheduleOverride = if (settings.firewallEnabled) schedOverride else null,
                    hasSchedule = hasSchedule,
                    expanded = expanded,
                    canExpand = canExpand,
                    onClickRow = {
                        if (canExpand) {
                            expandedKeys[group.ruleKey] = !expanded
                        } else if (!group.isSelfOrShizuku) {
                            onToggleGroupAllow(group, baseBlocked)
                        }
                    },
                    onQuickSchedule = { onQuickScheduleGroup(group) },
                    onToggleAllow = { allow -> onToggleGroupAllow(group, allow) }
                )
            }
        }
    }
}

@Composable
private fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    val bg by animateColorAsState(if (selected) p.accentContainer else p.elevatedBg, tween(180), label = "chipBg")
    val fg by animateColorAsState(if (selected) p.onAccentContainer else p.textSecondary, tween(180), label = "chipFg")
    Box(
        modifier = Modifier
            .bounceClickable(pressedScale = 0.94f, onClick = onClick)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun AppGroupRow(
    group: UidGroup,
    baseBlocked: Boolean,
    scheduleOverride: ScheduleAction?,
    hasSchedule: Boolean,
    expanded: Boolean,
    canExpand: Boolean,
    onClickRow: () -> Unit,
    onQuickSchedule: () -> Unit,
    onToggleAllow: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    val s = LocalStrings.current
    val shape = RoundedCornerShape(p.cardRadius)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.cardBg)
            .then(
                if (p.cardBorder.alpha > 0f) Modifier.border(1.dp, p.cardBorder, shape)
                else Modifier
            )
            .clickable(onClick = onClickRow)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconImage(
                packageName = group.primaryPackage,
                apkPath = group.primaryApkPath,
                size = 38.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = group.primaryLabel,
                        color = p.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (group.isSelfOrShizuku) {
                        StatusPill(s["badge_protected_self"], p.accentContainer, p.onAccentContainer)
                    } else if (scheduleOverride == ScheduleAction.BLOCK) {
                        StatusPill(s["badge_sched_block"], p.dangerBg, p.dangerFg)
                    } else if (scheduleOverride == ScheduleAction.ALLOW) {
                        StatusPill(s["badge_sched_allow"], p.accentContainer, p.onAccentContainer)
                    } else if (group.isCriticalProtected) {
                        StatusPill(s["badge_critical"], p.secondaryContainer, p.onSecondaryContainer)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val subtitle = if (canExpand) {
                    "UID ${group.uid} · ${s.fmt("pkg_count", group.packages.size)}"
                } else {
                    "${group.primaryPackage} · ${group.uid}"
                }
                Text(
                    text = subtitle,
                    color = p.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (!group.isSelfOrShizuku) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .bounceClickable(pressedScale = 0.90f, onClick = onQuickSchedule)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (hasSchedule) p.accentContainer else p.elevatedBg),
                    contentAlignment = Alignment.Center
                ) {
                    ClockIcon(
                        color = if (hasSchedule) p.onAccentContainer else p.textSecondary,
                        size = 15.dp,
                        strokeWidth = 1.7.dp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
            Column(horizontalAlignment = Alignment.End) {
                StyledSwitch(
                    checked = !baseBlocked,
                    enabled = !group.isSelfOrShizuku,
                    onCheckedChange = { allow -> onToggleAllow(allow) }
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (baseBlocked) s["badge_blocked"] else s["badge_allowed"],
                    color = if (baseBlocked) p.dangerFg else p.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        AnimatedVisibility(
            visible = canExpand && expanded,
            enter = expandVertically(tween(180)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, start = 50.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                group.packages.forEach { pkg ->
                    Text(
                        text = "${pkg.label} (${pkg.packageName})",
                        color = p.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private object IconMemoryCache {
    private val map = object : LinkedHashMap<String, ImageBitmap>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > 240
        }
    }

    @Synchronized
    fun get(key: String): ImageBitmap? = map[key]

    @Synchronized
    fun put(key: String, bmp: ImageBitmap) {
        map[key] = bmp
    }
}

@Composable
internal fun AppIconImage(packageName: String, apkPath: String?, size: Dp) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val bitmap by produceState<ImageBitmap?>(
        initialValue = IconMemoryCache.get(packageName),
        key1 = packageName,
        key2 = apkPath
    ) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val drawable = try {
                pm.getApplicationIcon(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                loadArchiveIcon(pm, apkPath)
            } catch (_: Throwable) {
                loadArchiveIcon(pm, apkPath)
            }
            if (drawable != null) {
                val img = drawableToBitmap(drawable, 96).asImageBitmap()
                IconMemoryCache.put(packageName, img)
                img
            } else {
                null
            }
        }
    }

    val shape = RoundedCornerShape(10.dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(p.elevatedBg),
            contentAlignment = Alignment.Center
        ) {
            ShieldSlashIcon(color = p.textMuted, size = 18.dp, strokeWidth = 1.6.dp)
        }
    }
}

private fun loadArchiveIcon(pm: PackageManager, apkPath: String?): Drawable? {
    if (apkPath.isNullOrBlank()) return null
    return try {
        val pkgInfo = pm.getPackageArchiveInfo(apkPath, 0) ?: return null
        val appInfo = pkgInfo.applicationInfo ?: return null
        appInfo.sourceDir = apkPath
        appInfo.publicSourceDir = apkPath
        appInfo.loadIcon(pm)
    } catch (_: Throwable) {
        null
    }
}

private fun drawableToBitmap(drawable: Drawable, targetPx: Int): Bitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return Bitmap.createScaledBitmap(drawable.bitmap, targetPx, targetPx, true)
    }
    val bmp = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp
}
