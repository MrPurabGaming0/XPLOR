package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val XplorDarkColorScheme = darkColorScheme(
    primary = VioletPrimary,
    onPrimary = TextPrimary,
    primaryContainer = VioletDeep,
    onPrimaryContainer = VioletBright,
    secondary = CyanSecondary,
    onSecondary = ObsidianBlack,
    secondaryContainer = CyanMuted,
    onSecondaryContainer = CyanSecondary,
    tertiary = IndigoTertiary,
    onTertiary = ObsidianBlack,
    background = ObsidianBlack,
    onBackground = TextPrimary,
    surface = CharcoalSurface,
    onSurface = TextPrimary,
    surfaceVariant = CharcoalCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = CharcoalSurface,
    surfaceContainer = CharcoalElevated,
    surfaceContainerHigh = CharcoalCard,
    outline = CharcoalOutline,
    outlineVariant = ColorTokens.SubtleDivider,
    error = StatusError,
    onError = ObsidianBlack
)

object ColorTokens {
    val SubtleDivider = androidx.compose.ui.graphics.Color(0xFF202536)
}

val XplorShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun XplorTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = XplorDarkColorScheme,
        typography = XplorTypography,
        shapes = XplorShapes,
        content = content
    )
}
