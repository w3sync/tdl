package com.tdl.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val TdlDarkColorScheme = darkColorScheme(
    primary = Color(0xFF5EEAD4),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF0F4C46),
    onPrimaryContainer = Color(0xFF99F6E4),
    secondary = Color(0xFF7DD3FC),
    onSecondary = Color(0xFF003547),
    secondaryContainer = Color(0xFF124559),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFFFCD34D),
    onTertiary = Color(0xFF3E2D00),
    tertiaryContainer = Color(0xFF553F00),
    onTertiaryContainer = Color(0xFFFDE68A),
    background = Color(0xFF0A1117),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF0D151D),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF17222D),
    onSurfaceVariant = Color(0xFF9FB1C1),
    outline = Color(0xFF334454),
    error = Color(0xFFFCA5A5),
    errorContainer = Color(0xFF5C1D24),
    onErrorContainer = Color(0xFFFECACA)
)

private val TdlLightColorScheme = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF115E59),
    secondary = Color(0xFF0284C7),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF075985),
    tertiary = Color(0xFFB45309),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF78350F),
    background = Color(0xFFF4F8FA),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2ECF0),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1)
)

@Composable
fun TdlTheme(
    themeMode: String = "system", // "system", "dark", "light"
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }

    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> TdlDarkColorScheme
        else -> TdlLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
