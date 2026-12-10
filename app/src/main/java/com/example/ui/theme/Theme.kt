package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val MdmeuLightColorScheme = lightColorScheme(
    primary = PgAccent,
    onPrimary = PgOnAccent,
    primaryContainer = PgAccentSoft,
    onPrimaryContainer = PgAccent,
    secondary = PgMuted,
    onSecondary = PgOnAccent,
    secondaryContainer = PgKeyBg,
    onSecondaryContainer = PgInk,
    tertiary = PgWarn,
    onTertiary = PgOnAccent,
    tertiaryContainer = PgWarnSoft,
    onTertiaryContainer = PgWarn,
    background = PgBg,
    onBackground = PgInk,
    surface = PgSurface,
    onSurface = PgInk,
    surfaceVariant = PgKeyBg,
    onSurfaceVariant = PgMuted,
    outline = PgLine,
    outlineVariant = PgLine,
    error = PgDanger,
    onError = PgOnAccent,
    errorContainer = PgDangerSoft,
    onErrorContainer = PgDanger
)

private val MdmeuShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MdmeuTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = MdmeuLightColorScheme,
        typography = Typography,
        shapes = MdmeuShapes,
        content = content
    )
}
