package app.maya.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val MayaColorScheme = lightColorScheme(
    primary = MayaColors.Accent,
    onPrimary = MayaColors.Surface,
    secondary = MayaColors.Teal,
    onSecondary = MayaColors.Surface,
    tertiary = MayaColors.AmberText,
    tertiaryContainer = MayaColors.AmberBg,
    onTertiaryContainer = MayaColors.AmberText,
    background = MayaColors.Ground,
    onBackground = MayaColors.Ink,
    surface = MayaColors.Surface,
    onSurface = MayaColors.Ink,
    surfaceVariant = MayaColors.Ground,
    onSurfaceVariant = MayaColors.Quiet,
    outline = MayaColors.Border,
    outlineVariant = MayaColors.Border,
    error = MayaColors.Danger,
    onError = MayaColors.Surface,
)

/** Wrap every Compose screen in this. */
@Composable
fun MayaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MayaColorScheme,
        typography = MayaTypography,
        shapes = MayaMaterialShapes,
        content = content,
    )
}
