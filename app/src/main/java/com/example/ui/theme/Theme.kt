package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AyraDarkColorScheme = darkColorScheme(
    primary = AyraMetallicPurple,
    onPrimary = AyraDeepBlack,
    primaryContainer = AyraVioletDeep,
    onPrimaryContainer = AyraTextPrimary,
    secondary = AyraSapphireBlue,
    onSecondary = AyraDeepBlack,
    secondaryContainer = AyraGraphiteBright,
    onSecondaryContainer = AyraTextPrimary,
    tertiary = AyraCyanHighlight,
    onTertiary = AyraDeepBlack,
    background = AyraDeepBlack,
    onBackground = AyraTextPrimary,
    surface = AyraGraphite,
    onSurface = AyraTextPrimary,
    surfaceVariant = AyraGraphiteElevated,
    onSurfaceVariant = AyraTextSecondary,
    surfaceContainerLowest = AyraDeepBlack,
    surfaceContainerLow = AyraGraphite,
    surfaceContainer = AyraGraphiteElevated,
    surfaceContainerHigh = AyraGraphiteBright,
    outline = AyraOutline,
    outlineVariant = AyraOutlineSubtle,
    error = AyraError,
    onError = AyraDeepBlack
)

val AyraShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AyraTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = AyraDarkColorScheme,
        typography = AyraTypography,
        shapes = AyraShapes,
        content = content
    )
}
