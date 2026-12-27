package dev.gitreel.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import dev.gitreel.app.data.model.ThemeMode

@Composable
fun GitReelTheme(
  themeMode: ThemeMode = ThemeMode.DARK,
  content: @Composable () -> Unit,
) {
  val isDark = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
  }
  val tokens = if (isDark) DarkGitReelColors else LightGitReelColors
  val m3Scheme = if (isDark) {
    darkColorScheme(
      primary = tokens.accent,
      onPrimary = tokens.textPrimary,
      background = tokens.canvas,
      onBackground = tokens.textPrimary,
      surface = tokens.surface,
      onSurface = tokens.textPrimary,
      surfaceVariant = tokens.surfaceElevated,
      onSurfaceVariant = tokens.textSecondary,
      outline = tokens.hairline,
      error = tokens.danger,
    )
  } else {
    lightColorScheme(
      primary = tokens.accent,
      onPrimary = tokens.surface,
      background = tokens.canvas,
      onBackground = tokens.textPrimary,
      surface = tokens.surface,
      onSurface = tokens.textPrimary,
      surfaceVariant = tokens.surfaceElevated,
      onSurfaceVariant = tokens.textSecondary,
      outline = tokens.hairline,
      error = tokens.danger,
    )
  }

  CompositionLocalProvider(LocalGitReelColors provides tokens) {
    MaterialTheme(
      colorScheme = m3Scheme,
      content = content,
    )
  }
}
