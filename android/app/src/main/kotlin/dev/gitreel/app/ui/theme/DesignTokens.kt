package dev.gitreel.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class GitReelColors(
  val isDark: Boolean,
  val canvas: Color,
  val surface: Color,
  val surfaceElevated: Color,
  val hairline: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textMuted: Color,
  val starGold: Color,
  val accent: Color,
  val gemBadgeBg: Color,
  val gemBadgeFg: Color,
  val danger: Color,
  val success: Color,
)

val DarkGitReelColors = GitReelColors(
  isDark = true,
  canvas = Color(0xFF0B0E14),
  surface = Color(0xFF131924),
  surfaceElevated = Color(0xFF1C2433),
  hairline = Color(0x14FFFFFF), // ~8% white
  textPrimary = Color(0xFFF0F6FC),
  textSecondary = Color(0xFFB1BAC4),
  textMuted = Color(0xFF8B949E),
  starGold = Color(0xFFE3B341),
  accent = Color(0xFF3B82F6),
  gemBadgeBg = Color(0x243FB950),
  gemBadgeFg = Color(0xFF56D364),
  danger = Color(0xFFF85149),
  success = Color(0xFF3FB950),
)

val LightGitReelColors = GitReelColors(
  isDark = false,
  canvas = Color(0xFFF5F7FA),
  surface = Color(0xFFFFFFFF),
  surfaceElevated = Color(0xFFEAEFF5),
  hairline = Color(0x14111827), // ~8% ink
  textPrimary = Color(0xFF111827),
  textSecondary = Color(0xFF374151),
  textMuted = Color(0xFF57606A),
  starGold = Color(0xFF9A6700),
  accent = Color(0xFF0969DA),
  gemBadgeBg = Color(0x1A1A7F37),
  gemBadgeFg = Color(0xFF1A7F37),
  danger = Color(0xFFCF222E),
  success = Color(0xFF1A7F37),
)

object GitReelTypography {
  val repoTitle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Bold,
    fontSize = 24.sp,
    lineHeight = 29.sp,
    letterSpacing = (-0.4).sp,
  )
  val hook = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 22.sp,
  )
  val summary = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 20.sp,
  )
  val statsMono = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 12.5.sp,
    lineHeight = 16.sp,
    fontFeatureSettings = "tnum",
  )
  val code = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 18.sp,
  )
  val chip = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 15.sp,
  )
}

val LocalGitReelColors = staticCompositionLocalOf { DarkGitReelColors }
