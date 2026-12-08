package tech.zakomi.zakdroid.core.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Colors of the VS Code-style workbench. Contrast of every text/background pair
 * is checked by `scripts/check_contrast.py` (WCAG AA: 4.5:1 text, 3:1 UI parts).
 */
@Immutable
data class WorkbenchColors(
    val activityBar: Color,
    val activityBarIcon: Color,
    val activityBarIconActive: Color,
    val activityBarIndicator: Color,
    val sideBar: Color,
    val sideBarHeader: Color,
    val editor: Color,
    val tabBar: Color,
    val tabActive: Color,
    val tabInactive: Color,
    val tabActiveText: Color,
    val tabInactiveText: Color,
    val tabActiveIndicator: Color,
    val panel: Color,
    val statusBar: Color,
    val statusBarText: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    /** Focus and active indicators; a background or border color, not for text. */
    val accent: Color,
    val accentText: Color,
    val selection: Color,
    val selectionText: Color,
    val listHover: Color,
    val error: Color,
    val warning: Color,
    val success: Color,
    val terminalBackground: Color,
    val terminalForeground: Color,
    val terminalCursor: Color,
)

/**
 * "zakomi Dark": the app's only theme, based on VS Code's Dark Modern palette.
 * Accent #0078D4 marks focus and the active tab; text links use VS Code's lighter
 * link blue, because #0078D4 is below 4.5:1 as text on these surfaces.
 */
val ZakomiDarkColors = WorkbenchColors(
    activityBar = Color(0xFF181818),
    activityBarIcon = Color(0xFF868686),
    activityBarIconActive = Color(0xFFD7D7D7),
    activityBarIndicator = Color(0xFF0078D4),
    sideBar = Color(0xFF181818),
    sideBarHeader = Color(0xFF181818),
    editor = Color(0xFF1F1F1F),
    tabBar = Color(0xFF181818),
    tabActive = Color(0xFF1F1F1F),
    tabInactive = Color(0xFF181818),
    tabActiveText = Color(0xFFFFFFFF),
    tabInactiveText = Color(0xFF9D9D9D),
    tabActiveIndicator = Color(0xFF0078D4),
    panel = Color(0xFF181818),
    statusBar = Color(0xFF181818),
    statusBarText = Color(0xFFCCCCCC),
    border = Color(0xFF2B2B2B),
    textPrimary = Color(0xFFCCCCCC),
    textSecondary = Color(0xFF9D9D9D),
    accent = Color(0xFF0078D4),
    accentText = Color(0xFF4DAAFC),
    selection = Color(0xFF0078D4),
    selectionText = Color(0xFFFFFFFF),
    listHover = Color(0xFF2A2D2E),
    error = Color(0xFFF85149),
    warning = Color(0xFFCCA700),
    success = Color(0xFF2EA043),
    terminalBackground = Color(0xFF181818),
    terminalForeground = Color(0xFFCCCCCC),
    terminalCursor = Color(0xFFAEAFAD),
)

val LocalWorkbenchColors = staticCompositionLocalOf { ZakomiDarkColors }
