package com.notonline.android.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import com.notonline.android.model.AccentOption
import com.notonline.android.model.ThemeColorMode
import com.notonline.android.model.UiStyle
import kotlin.math.roundToInt

@Immutable
data class NotOnlinePalette(
    val isDark: Boolean,
    val isPureBlack: Boolean,
    val uiStyle: UiStyle,
    val accentHex: String,
    val pageBg: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val elevatedBg: Color,
    val floatingBarBg: Color,
    val floatingBarBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val divider: Color,
    val accent: Color,
    val onAccent: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val heroIdleBg: Color,
    val heroIdleFg: Color,
    val heroIdleSubFg: Color,
    val heroIdleDecor: Color,
    val heroActiveBg: Color,
    val heroActiveFg: Color,
    val heroActiveSubFg: Color,
    val heroActiveDecor: Color,
    val heroTagBg: Color,
    val heroTagFg: Color,
    val switchTrackOff: Color,
    val switchTrackBorderOff: Color,
    val switchThumbOff: Color,
    val dangerBg: Color,
    val dangerFg: Color,
    val heroRadius: Dp,
    val tileRadius: Dp,
    val cardRadius: Dp,
    val pillRadius: Dp
)

val LocalPalette = staticCompositionLocalOf {
    buildPalette(UiStyle.MIUIX, ThemeColorMode.DARK, AccentOption.DEFAULT_HEX, systemDark = true)
}

fun buildPalette(
    style: UiStyle,
    colorMode: ThemeColorMode,
    accentHex: String,
    systemDark: Boolean
): NotOnlinePalette {
    val isDark = when (colorMode) {
        ThemeColorMode.LIGHT -> false
        ThemeColorMode.DARK, ThemeColorMode.PURE_BLACK -> true
        ThemeColorMode.SYSTEM -> systemDark
    }
    val isPureBlack = colorMode == ThemeColorMode.PURE_BLACK
    val normalized = AccentOption.normalizeHex(accentHex)
    val seed = parseHex(normalized)

    return if (style == UiStyle.MATERIAL) {
        buildMaterialPalette(seed, normalized, isDark, isPureBlack)
    } else {
        buildMiuixPalette(seed, normalized, isDark, isPureBlack)
    }
}

private fun buildMiuixPalette(seed: Color, hex: String, isDark: Boolean, isPureBlack: Boolean): NotOnlinePalette {
    var accent = if (isDark) mix(seed, Color.White, 0.12f) else mix(seed, Color.Black, 0.08f)
    if (!isDark && luminance(seed) > 0.48f) {
        accent = mix(seed, Color(0xFF1F4E30), 0.28f)
    }
    val onAccent = contrastFg(accent)

    return if (!isDark) {
        val heroActiveBg = mix(seed, Color.White, 0.78f)
        val heroActiveFg = mix(accent, Color(0xFF121418), 0.55f)
        NotOnlinePalette(
            isDark = false,
            isPureBlack = false,
            uiStyle = UiStyle.MIUIX,
            accentHex = hex,
            pageBg = Color(0xFFF7F7F7),
            cardBg = Color.White,
            cardBorder = Color(0x0E000000),
            elevatedBg = Color(0xFFEFEFF1),
            floatingBarBg = Color(0xF5FFFFFF),
            floatingBarBorder = Color(0x14000000),
            textPrimary = Color(0xFF18191C),
            textSecondary = Color(0xFF626670),
            textMuted = Color(0xFF8E929C),
            divider = Color(0x12000000),
            accent = accent,
            onAccent = onAccent,
            accentContainer = mix(seed, Color.White, 0.80f),
            onAccentContainer = mix(accent, Color(0xFF18181C), 0.45f),
            secondaryContainer = Color(0xFFEFF0F4),
            onSecondaryContainer = Color(0xFF2A2E38),
            heroIdleBg = Color.White,
            heroIdleFg = Color(0xFF18191C),
            heroIdleSubFg = Color(0xFF6A6E78),
            heroIdleDecor = mix(accent, Color(0xFFC8CEDA), 0.55f),
            heroActiveBg = heroActiveBg,
            heroActiveFg = heroActiveFg,
            heroActiveSubFg = mix(accent, Color(0xFF3A404A), 0.58f),
            heroActiveDecor = accent,
            heroTagBg = mix(accent, Color.White, 0.65f),
            heroTagFg = heroActiveFg,
            switchTrackOff = Color(0xFFE2E4E8),
            switchTrackBorderOff = Color.Transparent,
            switchThumbOff = Color.White,
            dangerBg = Color(0xFFFEE2E2),
            dangerFg = Color(0xFFB91C1C),
            heroRadius = 16.dp,
            tileRadius = 16.dp,
            cardRadius = 16.dp,
            pillRadius = 12.dp
        )
    } else {
        val pageBg = if (isPureBlack) Color.Black else Color(0xFF121214)
        val cardBg = if (isPureBlack) Color(0xFF141416) else Color(0xFF1E1E22)
        val elevated = if (isPureBlack) Color(0xFF1E1E22) else Color(0xFF2A2A30)
        NotOnlinePalette(
            isDark = true,
            isPureBlack = isPureBlack,
            uiStyle = UiStyle.MIUIX,
            accentHex = hex,
            pageBg = pageBg,
            cardBg = cardBg,
            cardBorder = Color(if (isPureBlack) 0x18FFFFFF else 0x10FFFFFF),
            elevatedBg = elevated,
            floatingBarBg = if (isPureBlack) Color(0xF216161A) else Color(0xF2222228),
            floatingBarBorder = Color(0x1AFFFFFF),
            textPrimary = Color(0xFFF2F2F5),
            textSecondary = Color(0xFFA6AAB4),
            textMuted = Color(0xFF787C86),
            divider = Color(0x14FFFFFF),
            accent = accent,
            onAccent = onAccent,
            accentContainer = mix(seed, cardBg, 0.72f),
            onAccentContainer = mix(seed, Color.White, 0.62f),
            secondaryContainer = if (isPureBlack) Color(0xFF222226) else Color(0xFF2E2F36),
            onSecondaryContainer = Color(0xFFE4E6EC),
            heroIdleBg = cardBg,
            heroIdleFg = Color(0xFFF2F2F5),
            heroIdleSubFg = Color(0xFF9EA2AC),
            heroIdleDecor = mix(accent, Color(0xFF6E727C), 0.62f),
            heroActiveBg = mix(seed, if (isPureBlack) Color(0xFF0E0E10) else Color(0xFF16161A), 0.74f),
            heroActiveFg = Color(0xFFF5F6F8),
            heroActiveSubFg = mix(seed, Color(0xFFD2D6DE), 0.62f),
            heroActiveDecor = accent,
            heroTagBg = mix(seed, cardBg, 0.56f),
            heroTagFg = mix(seed, Color.White, 0.68f),
            switchTrackOff = if (isPureBlack) Color(0xFF2C2C32) else Color(0xFF3A3B42),
            switchTrackBorderOff = Color.Transparent,
            switchThumbOff = Color(0xFFDCDDE4),
            dangerBg = Color(0xFF5C1A1E),
            dangerFg = Color(0xFFFECACA),
            heroRadius = 16.dp,
            tileRadius = 16.dp,
            cardRadius = 16.dp,
            pillRadius = 12.dp
        )
    }
}

private fun buildMaterialPalette(seed: Color, hex: String, isDark: Boolean, isPureBlack: Boolean): NotOnlinePalette {
    var accent = if (isDark) mix(seed, Color.White, 0.18f) else mix(seed, Color(0xFF16241B), 0.14f)
    if (!isDark && luminance(seed) > 0.48f) {
        accent = mix(seed, Color(0xFF184A2C), 0.34f)
    }
    val onAccent = contrastFg(accent)

    return if (!isDark) {
        val pageBg = mix(seed, Color(0xFFF6F7F5), 0.94f)
        val accentContainer = mix(seed, Color.White, 0.68f)
        val onAccentContainer = mix(accent, Color(0xFF0E1410), 0.48f)
        val heroIdleBg = mix(seed, Color(0xFFEBEEF0), 0.88f)
        NotOnlinePalette(
            isDark = false,
            isPureBlack = false,
            uiStyle = UiStyle.MATERIAL,
            accentHex = hex,
            pageBg = pageBg,
            cardBg = mix(seed, Color.White, 0.985f),
            cardBorder = Color.Transparent,
            elevatedBg = mix(seed, Color(0xFFE7EBE8), 0.88f),
            floatingBarBg = mix(seed, Color(0xFFEEF2EF), 0.90f),
            floatingBarBorder = Color(0x12000000),
            textPrimary = Color(0xFF191C1A),
            textSecondary = Color(0xFF4C5450),
            textMuted = Color(0xFF78827C),
            divider = pageBg,
            accent = accent,
            onAccent = onAccent,
            accentContainer = accentContainer,
            onAccentContainer = onAccentContainer,
            secondaryContainer = mix(seed, Color(0xFFE4E8E5), 0.82f),
            onSecondaryContainer = Color(0xFF1E2620),
            heroIdleBg = heroIdleBg,
            heroIdleFg = Color(0xFF191C1A),
            heroIdleSubFg = Color(0xFF4C5450),
            heroIdleDecor = mix(accent, heroIdleBg, 0.78f),
            heroActiveBg = accentContainer,
            heroActiveFg = onAccentContainer,
            heroActiveSubFg = mix(onAccentContainer, accentContainer, 0.25f),
            heroActiveDecor = mix(accent, accentContainer, 0.65f),
            heroTagBg = onAccentContainer,
            heroTagFg = accentContainer,
            switchTrackOff = mix(seed, Color(0xFFE7EBE8), 0.88f),
            switchTrackBorderOff = Color(0xFF78827C),
            switchThumbOff = Color(0xFF707872),
            dangerBg = Color(0xFFFFDAD6),
            dangerFg = Color(0xFF93000A),
            heroRadius = 28.dp,
            tileRadius = 22.dp,
            cardRadius = 22.dp,
            pillRadius = 20.dp
        )
    } else {
        val pageBg = if (isPureBlack) Color.Black else mix(seed, Color(0xFF121413), 0.94f)
        val cardBg = if (isPureBlack) mix(seed, Color(0xFF151816), 0.94f) else mix(seed, Color(0xFF1D211E), 0.92f)
        val elevated = if (isPureBlack) mix(seed, Color(0xFF232825), 0.90f) else mix(seed, Color(0xFF2A302C), 0.88f)
        val accentContainer = mix(seed, if (isPureBlack) Color(0xFF121814) else Color(0xFF1E2822), 0.62f)
        val onAccentContainer = mix(seed, Color.White, 0.66f)
        NotOnlinePalette(
            isDark = true,
            isPureBlack = isPureBlack,
            uiStyle = UiStyle.MATERIAL,
            accentHex = hex,
            pageBg = pageBg,
            cardBg = cardBg,
            cardBorder = Color(if (isPureBlack) 0x14FFFFFF else 0x00FFFFFF),
            elevatedBg = elevated,
            floatingBarBg = if (isPureBlack) mix(seed, Color(0xFF171A18), 0.92f) else mix(seed, Color(0xFF242926), 0.90f),
            floatingBarBorder = Color(0x18FFFFFF),
            textPrimary = Color(0xFFE6ECE8),
            textSecondary = Color(0xFFB2BCB6),
            textMuted = Color(0xFF849088),
            divider = pageBg,
            accent = accent,
            onAccent = onAccent,
            accentContainer = accentContainer,
            onAccentContainer = onAccentContainer,
            secondaryContainer = mix(seed, if (isPureBlack) Color(0xFF202622) else Color(0xFF2D3530), 0.80f),
            onSecondaryContainer = mix(seed, Color(0xFFE6ECE8), 0.78f),
            heroIdleBg = cardBg,
            heroIdleFg = Color(0xFFE6ECE8),
            heroIdleSubFg = Color(0xFFAAB4AE),
            heroIdleDecor = mix(accent, cardBg, 0.80f),
            heroActiveBg = accentContainer,
            heroActiveFg = onAccentContainer,
            heroActiveSubFg = mix(onAccentContainer, accentContainer, 0.28f),
            heroActiveDecor = mix(accent, accentContainer, 0.58f),
            heroTagBg = onAccentContainer,
            heroTagFg = accentContainer,
            switchTrackOff = elevated,
            switchTrackBorderOff = Color(0xFF8A948E),
            switchThumbOff = Color(0xFF909C94),
            dangerBg = Color(0xFF93000A),
            dangerFg = Color(0xFFFFDAD6),
            heroRadius = 28.dp,
            tileRadius = 22.dp,
            cardRadius = 22.dp,
            pillRadius = 20.dp
        )
    }
}

@Composable
fun NotOnlineTheme(
    uiStyle: UiStyle,
    colorMode: ThemeColorMode,
    accentHex: String,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val palette = buildPalette(uiStyle, colorMode, accentHex, systemDark)
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !palette.isDark
                isAppearanceLightNavigationBars = !palette.isDark
            }
        }
    }

    CompositionLocalProvider(LocalPalette provides palette) {
        content()
    }
}

fun parseHex(hex: String): Color {
    val clean = AccentOption.normalizeHex(hex).removePrefix("#")
    val value = clean.toLong(16)
    val r = ((value shr 16) and 0xFF).toInt()
    val g = ((value shr 8) and 0xFF).toInt()
    val b = (value and 0xFF).toInt()
    return Color(r, g, b)
}

private fun mix(a: Color, b: Color, weightB: Float): Color {
    val w = weightB.coerceIn(0f, 1f)
    val inv = 1f - w
    return Color(
        red = ((a.red * inv + b.red * w) * 255f).roundToInt().coerceIn(0, 255),
        green = ((a.green * inv + b.green * w) * 255f).roundToInt().coerceIn(0, 255),
        blue = ((a.blue * inv + b.blue * w) * 255f).roundToInt().coerceIn(0, 255)
    )
}

private fun luminance(c: Color): Float = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

private fun contrastFg(bg: Color): Color = if (luminance(bg) > 0.56f) Color(0xFF141816) else Color.White
