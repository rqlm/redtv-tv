package com.redtv.tv.ui.theme

import android.content.res.Configuration
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 「放映厅 · 红幕鎏金」设计 token（2026-12-18 用户裁定 UI/UX 重做，设计稿见
 * docs/superpowers/specs/2026-12-18-ui-redesign-design.md）。
 *
 * 颜色语义单一职责（HIG color.md › Best practices：同一颜色只表达一种含义）：
 * - 正红 [Crimson]：品牌与主操作（播放按钮、选中指示、进度）；
 * - 鎏金 [Gold]：**只做焦点环**（focus-and-selection：全 App 焦点外观一致）；
 * - 象牙白 [Ivory] / 暖灰 [Muted]：正文与次要信息；
 * - [Ink] / [Surface] / [Raised]：背景层级。
 *
 * 对比度（WCAG 2.x，2026-12-18 计算）：ivory/ink 17.14:1、muted/ink 10.44:1、
 * 白字/crimson 5.62:1、gold/ink 10.35:1、error/ink 8.58:1、crimsonText/ink 8.55:1。
 */
object RedtvTokens {
    val Ink = Color(0xFF0F0B0A)
    val Surface = Color(0xFF1C1513)
    val Raised = Color(0xFF2A201C)
    val Hairline = Color(0xFF3A2C26)
    val Ivory = Color(0xFFF6EFE4)
    val Muted = Color(0xFFC9BBAE)
    val Crimson = Color(0xFFC62828)
    val CrimsonDeep = Color(0xFF8E1B1B)
    val CrimsonText = Color(0xFFFF8A7A)
    val Gold = Color(0xFFE9B44C)
    val Error = Color(0xFFFF8A80)
    val GlassPrimary = Crimson.copy(alpha = 0.96f)
    val GlassLight = Color.White.copy(alpha = 0.06f)
    val Scrim = Color(0xCC000000)
    // 玻璃最亮处仍需保证白色视频上缓冲指示器与文字可辨。
    val ScrimSoft = Color(0xC4211B1B)

    /** 10 英尺安全区页边距 */
    val PageHorizontal = 48.dp
    val RadiusCard = 12.dp
    val FocusRingWidth = 3.dp
    const val ScaleFocused = 1.05f
}

private val cinemaScheme = darkColorScheme(
    primary = RedtvTokens.Crimson,
    onPrimary = Color.White,
    // 次色 = 鎏金，仅作焦点环；强调文字走 tertiary（CrimsonText），不要拿 secondary 当信息色
    secondary = RedtvTokens.Gold,
    onSecondary = RedtvTokens.Ink,
    tertiary = RedtvTokens.CrimsonText,
    onTertiary = RedtvTokens.Ink,
    background = RedtvTokens.Ink,
    onBackground = RedtvTokens.Ivory,
    surface = RedtvTokens.Surface,
    onSurface = RedtvTokens.Ivory,
    surfaceVariant = RedtvTokens.Raised,
    onSurfaceVariant = RedtvTokens.Muted,
    outline = RedtvTokens.Hairline,
    outlineVariant = RedtvTokens.Hairline,
    error = RedtvTokens.Error,
    onError = RedtvTokens.Ink
)

// 适老化字阶：10 英尺观看距离下的 6 级层次（行高随字号给足，正文 22/32）
private val dayScheme = lightColorScheme(
    primary = RedtvTokens.Crimson, onPrimary = Color.White,
    secondary = Color(0xFF98620A), onSecondary = Color.White,
    tertiary = RedtvTokens.CrimsonDeep, onTertiary = Color.White,
    background = Color(0xFFFFF9F4), onBackground = RedtvTokens.Surface,
    surface = Color(0xFFFFFDFC), onSurface = RedtvTokens.Surface,
    surfaceVariant = Color(0xFFF0E6DF), onSurfaceVariant = Color(0xFF584940),
    outline = Color(0xFF87756A), outlineVariant = Color(0xFFDBCBC2),
    error = Color(0xFFAC2424), onError = Color.White
)

private val typography = Typography(
    displaySmall = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
    headlineMedium = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 22.sp, lineHeight = 32.sp),
    bodyMedium = TextStyle(fontSize = 20.sp, lineHeight = 30.sp),
    bodySmall = TextStyle(fontSize = 18.sp, lineHeight = 26.sp),
    labelLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun RedtvTheme(content: @Composable () -> Unit) {
    val tv = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
    val colors = if (tv || isSystemInDarkTheme()) cinemaScheme else dayScheme
    val motion = systemMotionEnabled()
    MaterialTheme(colorScheme = colors, typography = typography) {
        CompositionLocalProvider(
            LocalMotionEnabled provides motion,
            LocalIndication provides ControlIndication,
            content = content
        )
    }
}
