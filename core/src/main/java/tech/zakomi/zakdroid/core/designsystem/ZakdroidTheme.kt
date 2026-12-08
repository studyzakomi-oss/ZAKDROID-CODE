package tech.zakomi.zakdroid.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

/** Material colors for dialogs, menus, sheets and fields, from the same Dark Modern palette. */
private val ZakomiDarkScheme = darkColorScheme(
    primary = ZakomiDarkColors.accentText,
    onPrimary = Color(0xFF000000),
    primaryContainer = ZakomiDarkColors.accent,
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = ZakomiDarkColors.textSecondary,
    onSecondary = ZakomiDarkColors.editor,
    background = ZakomiDarkColors.editor,
    onBackground = ZakomiDarkColors.textPrimary,
    surface = ZakomiDarkColors.sideBar,
    onSurface = ZakomiDarkColors.textPrimary,
    surfaceVariant = ZakomiDarkColors.listHover,
    onSurfaceVariant = ZakomiDarkColors.textSecondary,
    surfaceContainerLowest = ZakomiDarkColors.sideBar,
    surfaceContainerLow = ZakomiDarkColors.sideBar,
    surfaceContainer = Color(0xFF202020),
    surfaceContainerHigh = Color(0xFF252526),
    surfaceContainerHighest = ZakomiDarkColors.listHover,
    inverseSurface = ZakomiDarkColors.textPrimary,
    inverseOnSurface = ZakomiDarkColors.editor,
    outline = Color(0xFF454545),
    outlineVariant = ZakomiDarkColors.border,
    error = ZakomiDarkColors.error,
    onError = Color(0xFF000000),
    scrim = Color(0xFF000000),
)

/** The app's only theme, "zakomi Dark". */
@Composable
fun ZakdroidTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalWorkbenchColors provides ZakomiDarkColors) {
        MaterialTheme(
            colorScheme = ZakomiDarkScheme,
            typography = ZakdroidTypography,
            content = content,
        )
    }
}

/** Shorthand for the current workbench palette. */
val WorkbenchTheme: WorkbenchColors
    @Composable get() = LocalWorkbenchColors.current
