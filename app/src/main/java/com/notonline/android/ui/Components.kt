package com.notonline.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notonline.android.model.UiStyle
import com.notonline.android.theme.LocalPalette

// 带轻微回弹缩放的点击效果
fun Modifier.bounceClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pressScale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val p = LocalPalette.current
    val radius by animateDpAsState(targetValue = p.cardRadius, animationSpec = tween(220), label = "cardRadius")
    val bg by animateColorAsState(targetValue = p.cardBg, animationSpec = tween(220), label = "cardBg")
    val border by animateColorAsState(targetValue = p.cardBorder, animationSpec = tween(220), label = "cardBorder")
    val shape = RoundedCornerShape(radius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = 0.85f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .clip(shape)
            .background(bg)
            .then(
                if (border.alpha > 0f) Modifier.border(1.dp, border, shape)
                else Modifier
            ),
        content = content
    )
}

@Composable
fun SectionLabel(text: String) {
    val p = LocalPalette.current
    Text(
        text = text,
        color = p.textSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 14.dp, top = 14.dp, bottom = 7.dp)
    )
}

@Composable
fun CardDivider() {
    val p = LocalPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(p.divider)
    )
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(containerColor, animationSpec = tween(200), label = "pillBg")
    val fg by animateColorAsState(contentColor, animationSpec = tween(200), label = "pillFg")
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 3.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun PillButton(
    text: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val p = LocalPalette.current
    val radius by animateDpAsState(p.pillRadius, animationSpec = tween(200), label = "btnRadius")
    val bg by animateColorAsState(
        targetValue = if (enabled) containerColor else containerColor.copy(alpha = 0.45f),
        animationSpec = tween(200),
        label = "btnBg"
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) contentColor else contentColor.copy(alpha = 0.6f),
        animationSpec = tween(200),
        label = "btnFg"
    )
    Box(
        modifier = modifier
            .bounceClickable(enabled = enabled, pressedScale = 0.94f, onClick = onClick)
            .clip(RoundedCornerShape(radius))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun <T> SegmentedChoice(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalPalette.current
    val radius by animateDpAsState(p.pillRadius, animationSpec = tween(200), label = "segRadius")
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            val bg by animateColorAsState(
                targetValue = if (isSelected) p.accentContainer else p.elevatedBg,
                animationSpec = tween(200),
                label = "segBg"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) p.onAccentContainer else p.textSecondary,
                animationSpec = tween(200),
                label = "segFg"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .bounceClickable(pressedScale = 0.97f) { onSelect(value) }
                    .clip(RoundedCornerShape(radius))
                    .background(bg)
                    .padding(horizontal = 6.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun StyledSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val p = LocalPalette.current
    val isMaterial = p.uiStyle == UiStyle.MATERIAL

    val trackWidth by animateDpAsState(
        targetValue = if (isMaterial) 48.dp else 44.dp,
        animationSpec = tween(200),
        label = "trackW"
    )
    val trackHeight by animateDpAsState(
        targetValue = if (isMaterial) 28.dp else 25.dp,
        animationSpec = tween(200),
        label = "trackH"
    )
    val targetThumbSize = if (isMaterial) {
        if (checked) 20.dp else 14.dp
    } else {
        19.dp
    }
    val thumbSize by animateDpAsState(
        targetValue = targetThumbSize,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "thumbSize"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackWidth - targetThumbSize - 4.dp else if (isMaterial) 6.dp else 3.dp,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "thumbOffset"
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> p.switchTrackOff.copy(alpha = 0.45f)
            checked -> p.accent
            else -> p.switchTrackOff
        },
        animationSpec = tween(200),
        label = "trackColor"
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            !enabled -> p.switchThumbOff.copy(alpha = 0.55f)
            checked -> p.onAccent
            else -> p.switchThumbOff
        },
        animationSpec = tween(200),
        label = "thumbColor"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isMaterial && !checked) p.switchTrackBorderOff else Color.Transparent,
        animationSpec = tween(200),
        label = "borderColor"
    )

    Box(
        modifier = Modifier
            .size(width = trackWidth, height = trackHeight)
            .clip(CircleShape)
            .background(trackColor)
            .then(
                if (borderColor.alpha > 0f) Modifier.border(1.5.dp, borderColor, CircleShape)
                else Modifier
            )
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .padding(start = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = p.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = p.textSecondary,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        StyledSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// 轻量矢量图标
@Composable
fun ShieldSlashIcon(color: Color, size: Dp = 20.dp, strokeWidth: Dp = 2.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = strokeWidth.toPx()
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.10f)
            lineTo(w * 0.84f, h * 0.24f)
            lineTo(w * 0.84f, h * 0.52f)
            cubicTo(w * 0.84f, h * 0.72f, w * 0.68f, h * 0.86f, w * 0.50f, h * 0.92f)
            cubicTo(w * 0.32f, h * 0.86f, w * 0.16f, h * 0.72f, w * 0.16f, h * 0.52f)
            lineTo(w * 0.16f, h * 0.24f)
            close()
        }
        drawPath(path, color = color, style = Stroke(width = sw, join = StrokeJoin.Round))
        drawLine(
            color = color,
            start = Offset(w * 0.30f, h * 0.70f),
            end = Offset(w * 0.70f, h * 0.30f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun SyncIcon(color: Color, size: Dp = 18.dp, strokeWidth: Dp = 2.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = strokeWidth.toPx()
        val pad = sw * 1.1f
        drawArc(
            color = color,
            startAngle = 25f,
            sweepAngle = 295f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = Size(this.size.width - pad * 2, this.size.height - pad * 2),
            style = Stroke(width = sw, cap = StrokeCap.Round)
        )
        val ax = this.size.width * 0.78f
        val ay = this.size.height * 0.28f
        drawLine(color, Offset(ax - sw * 1.8f, ay), Offset(ax, ay), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color, Offset(ax, ay), Offset(ax, ay + sw * 1.8f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
fun SearchIcon(color: Color, size: Dp = 16.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 1.8.dp.toPx()
        val r = this.size.minDimension * 0.30f
        val cx = this.size.width * 0.42f
        val cy = this.size.height * 0.42f
        drawCircle(color, radius = r, center = Offset(cx, cy), style = Stroke(width = sw))
        drawLine(
            color = color,
            start = Offset(cx + r * 0.72f, cy + r * 0.72f),
            end = Offset(this.size.width * 0.86f, this.size.height * 0.86f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun HomeNavIcon(color: Color, size: Dp = 17.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.12f, h * 0.45f)
            lineTo(w * 0.50f, h * 0.12f)
            lineTo(w * 0.88f, h * 0.45f)
            lineTo(w * 0.88f, h * 0.88f)
            lineTo(w * 0.62f, h * 0.88f)
            lineTo(w * 0.62f, h * 0.60f)
            lineTo(w * 0.38f, h * 0.60f)
            lineTo(w * 0.38f, h * 0.88f)
            lineTo(w * 0.12f, h * 0.88f)
            close()
        }
        drawPath(path, color = color, style = Stroke(width = 1.8.dp.toPx(), join = StrokeJoin.Round))
    }
}

@Composable
fun AppsNavIcon(color: Color, size: Dp = 17.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.7.dp.toPx()
        val cell = w * 0.30f
        val left = w * 0.14f
        val right = w * 0.56f
        val top = h * 0.14f
        val bottom = h * 0.56f
        drawRect(color, Offset(left, top), Size(cell, cell), style = Stroke(sw, join = StrokeJoin.Round))
        drawRect(color, Offset(right, top), Size(cell, cell), style = Stroke(sw, join = StrokeJoin.Round))
        drawRect(color, Offset(left, bottom), Size(cell, cell), style = Stroke(sw, join = StrokeJoin.Round))
        drawRect(color, Offset(right, bottom), Size(cell, cell), style = Stroke(sw, join = StrokeJoin.Round))
    }
}

@Composable
fun SettingsNavIcon(color: Color, size: Dp = 17.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val rOuter = this.size.minDimension * 0.36f
        val rInner = this.size.minDimension * 0.16f
        val sw = 1.8.dp.toPx()
        drawCircle(color = color, radius = rOuter, center = Offset(cx, cy), style = Stroke(width = sw))
        drawCircle(color = color, radius = rInner, center = Offset(cx, cy), style = Stroke(width = sw))
    }
}

@Composable
fun ClockIcon(color: Color, size: Dp = 17.dp, strokeWidth: Dp = 1.8.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.40f
        val sw = strokeWidth.toPx()
        drawCircle(color = color, radius = r, center = Offset(cx, cy), style = Stroke(width = sw))
        drawLine(
            color = color,
            start = Offset(cx, cy),
            end = Offset(cx, cy - r * 0.56f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(cx, cy),
            end = Offset(cx + r * 0.42f, cy + r * 0.16f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun PlusIcon(color: Color, size: Dp = 16.dp, strokeWidth: Dp = 2.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val half = this.size.minDimension * 0.34f
        val sw = strokeWidth.toPx()
        drawLine(color, Offset(cx - half, cy), Offset(cx + half, cy), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color, Offset(cx, cy - half), Offset(cx, cy + half), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
fun CheckCircleDecor(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.42f
        val sw = this.size.minDimension * 0.08f
        drawCircle(color = color, radius = r, center = Offset(cx, cy), style = Stroke(width = sw))
        val path = Path().apply {
            moveTo(cx - r * 0.36f, cy + r * 0.02f)
            lineTo(cx - r * 0.08f, cy + r * 0.30f)
            lineTo(cx + r * 0.40f, cy - r * 0.24f)
        }
        drawPath(path = path, color = color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ConcentricRingsDecor(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val center = Offset(this.size.width * 0.86f, this.size.height * 0.82f)
        drawCircle(color = color.copy(alpha = 0.28f), radius = 92.dp.toPx(), center = center, style = Stroke(width = 14.dp.toPx()))
        drawCircle(color = color.copy(alpha = 0.22f), radius = 60.dp.toPx(), center = center, style = Stroke(width = 14.dp.toPx()))
        drawCircle(color = color.copy(alpha = 0.18f), radius = 28.dp.toPx(), center = center)
    }
}
