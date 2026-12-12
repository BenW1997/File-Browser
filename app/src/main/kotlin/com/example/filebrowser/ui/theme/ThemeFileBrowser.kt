package com.example.filebrowser.ui.theme

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * OLED Dark-Mode Palette
 */
val OLEDBlack = Color(0xFF000000)
val OLEDSurface = Color(0xFF0D0D10)
val OLEDContainer = Color(0xFF16161B)
val OLEDDivider = Color(0xFF24242C)
val ElectricCyan = Color(0xFF00E5FF)

/**
 * Custom Material 3 ColorScheme for OLED Dark Mode.
 */
private val OLEDDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = Color.Black,
    primaryContainer = OLEDContainer,
    onPrimaryContainer = ElectricCyan,
    secondary = ElectricCyan,
    onSecondary = Color.Black,
    tertiary = ElectricCyan,
    onTertiary = Color.Black,
    background = OLEDBlack,
    onBackground = Color.White,
    surface = OLEDSurface,
    onSurface = Color.White,
    surfaceVariant = OLEDContainer,
    onSurfaceVariant = Color(0xFFB0B0B0),
    surfaceContainerLowest = OLEDBlack,
    surfaceContainerLow = Color(0xFF0F0F13),
    surfaceContainer = OLEDContainer,
    surfaceContainerHigh = Color(0xFF1D1D24),
    surfaceContainerHighest = OLEDDivider,
    outline = OLEDDivider,
    outlineVariant = OLEDDivider,
    error = Color(0xFFCF6679),
    onError = Color.Black,
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun FileBrowserTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    useOledTheme: Boolean = true,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        useOledTheme && darkTheme -> OLEDDarkColorScheme
        useDynamicColor && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}