package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val NovaDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldOnPrimary,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldOnContainer,
    secondary = SkySecondary,
    onSecondary = Color(0xFF042538),
    secondaryContainer = SkyContainer,
    onSecondaryContainer = SkyOnContainer,
    tertiary = WarmAmberTertiary,
    background = ObsidianBg,
    onBackground = InkWhite,
    surface = SlateSurface,
    onSurface = InkWhite,
    surfaceVariant = SlateContainer,
    onSurfaceVariant = InkMuted,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateContainer,
    surfaceContainerHigh = SlateContainerHigh,
    outline = SlateBorder,
    outlineVariant = SlateBorder,
    error = ErrorRedDark
)

private val NovaLightColorScheme = lightColorScheme(
    primary = DeepEmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = DeepEmeraldContainer,
    onPrimaryContainer = DeepEmeraldOnContainer,
    secondary = DeepSkySecondary,
    onSecondary = Color.White,
    secondaryContainer = DeepSkyContainer,
    onSecondaryContainer = DeepSkyOnContainer,
    tertiary = WarmAmberTertiary,
    background = AlabasterBg,
    onBackground = InkCharcoal,
    surface = CrispWhiteSurface,
    onSurface = InkCharcoal,
    surfaceVariant = MistContainer,
    onSurfaceVariant = InkSlate,
    surfaceContainerLow = CrispWhiteSurface,
    surfaceContainer = MistContainer,
    surfaceContainerHigh = MistContainerHigh,
    outline = MistBorder,
    outlineVariant = MistBorder,
    error = ErrorRed
)

val NovaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NovaChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> NovaDarkColorScheme
        else -> NovaLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = NovaTypography,
        shapes = NovaShapes,
        content = content
    )
}
