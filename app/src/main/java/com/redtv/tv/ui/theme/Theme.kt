package com.redtv.tv.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 适老化：深色高对比底 + 正红主色 + 22sp 起步字号
private val RedPrimary = Color(0xFFD84315)
val RedDeep = Color(0xFFB71C1C)
private val Gold = Color(0xFFFFC107)
private val Bg = Color(0xFF150E0C)
private val Surface = Color(0xFF2A1C17)
private val TextMain = Color(0xFFF7F2EC)

private val colorScheme = darkColorScheme(
    primary = RedPrimary,
    onPrimary = Color.White,
    secondary = Gold,
    onSecondary = Color.Black,
    background = Bg,
    onBackground = TextMain,
    surface = Surface,
    onSurface = TextMain,
    error = Color(0xFFEF9A9A),
    onError = Color.Black
)

// 大字号排印
private val typography = Typography(
    displaySmall = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 22.sp),
    bodyMedium = TextStyle(fontSize = 22.sp),
    labelLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun RedtvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
}
