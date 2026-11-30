package com.donsik.sideb.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.donsik.sideb.R

/** 16비트 레트로 다크 네온 팔레트 — music_ui_dark_pixel.png 기준 */
object Palette {
    val Bg = Color(0xFF14141E)
    val BgDeep = Color(0xFF0B0B12)
    val Panel = Color(0xFF1C1C28)
    val Panel2 = Color(0xFF232334)
    val Panel3 = Color(0xFF2E2E42)
    val Bevel = Color(0xFF3D3D56)
    val Border = Color(0xFF3A3A52)
    val BorderDim = Color(0xFF272738)
    val Cyan = Color(0xFF22E0E0)
    val CyanDim = Color(0xFF158F97)
    val CyanDark = Color(0xFF0E4A52)
    val Purple = Color(0xFFA45CFF)
    val PurpleDim = Color(0xFF6D3BB0)
    val Pink = Color(0xFFFF5FA8)
    val Amber = Color(0xFFFFC24B)
    val Text = Color(0xFFE9E9F5)
    val TextDim = Color(0xFF8C8CA8)
    val TextFaint = Color(0xFF5A5A76)
    val Black = Color(0xFF07070C)
}

/** Neo둥근모(한글 픽셀 폰트, OFL) — 본문·제목 */
val PixelFont = FontFamily(Font(R.font.neodgm, FontWeight.Normal))

/** Press Start 2P — 숫자·짧은 영문 라벨용 */
val TerminalFont = FontFamily(Font(R.font.pressstart2p, FontWeight.Normal))

fun pixelStyle(size: Int, color: Color = Palette.Text, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = PixelFont,
    fontSize = size.sp,
    color = color,
    fontWeight = weight,
    lineHeight = (size * 1.42f).sp,
    letterSpacing = 0.sp
)

fun terminalStyle(size: Int, color: Color = Palette.TextDim) = TextStyle(
    fontFamily = TerminalFont,
    fontSize = size.sp,
    color = color,
    lineHeight = (size * 1.6f).sp,
    letterSpacing = 0.sp
)

private val SideBColorScheme = darkColorScheme(
    primary = Palette.Cyan,
    onPrimary = Palette.BgDeep,
    secondary = Palette.Purple,
    onSecondary = Palette.BgDeep,
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Panel,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Panel2,
    onSurfaceVariant = Palette.TextDim,
    outline = Palette.Border,
    error = Palette.Pink
)

private val SideBTypography = Typography(
    bodyLarge = pixelStyle(16),
    bodyMedium = pixelStyle(15),
    bodySmall = pixelStyle(13, Palette.TextDim),
    titleLarge = pixelStyle(22, Palette.Text),
    titleMedium = pixelStyle(18, Palette.Text),
    titleSmall = pixelStyle(15, Palette.Text),
    labelLarge = pixelStyle(14, Palette.TextDim),
    labelMedium = pixelStyle(12, Palette.TextDim),
    labelSmall = pixelStyle(11, Palette.TextFaint)
)

@Composable
fun SideBTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SideBColorScheme,
        typography = SideBTypography,
        content = content
    )
}

val PixelRadius = 6.dp
val PanelRadius = 10.dp
val DeckRadius = 18.dp
val CardShape = RoundedCornerShape(8.dp)
