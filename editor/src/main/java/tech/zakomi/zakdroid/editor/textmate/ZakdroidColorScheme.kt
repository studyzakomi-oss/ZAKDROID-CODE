package tech.zakomi.zakdroid.editor.textmate

import android.graphics.Color
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry

/**
 * TextMate color scheme plus the editor chrome that VS Code themes do not cover
 * (line-number panel, handles, scrollbars, sticky-scroll divider), in the
 * "zakomi Dark" (VS Code Dark Modern) palette.
 * Re-applied automatically whenever [ThemeRegistry] switches theme.
 */
class ZakdroidColorScheme(registry: ThemeRegistry) :
    TextMateColorScheme(registry, registry.currentThemeModel) {

    override fun applyDefault() {
        super.applyDefault()
        val background = getColor(WHOLE_BACKGROUND)
        setColor(LINE_NUMBER_BACKGROUND, background)
        setColor(LINE_NUMBER_PANEL, WIDGET)
        setColor(LINE_NUMBER_PANEL_TEXT, TEXT)
        setColor(LINE_DIVIDER, Color.TRANSPARENT)
        setColor(SELECTION_HANDLE, ACCENT)
        setColor(SELECTION_INSERT, ACCENT)
        setColor(SCROLL_BAR_THUMB, 0x66797979)
        setColor(SCROLL_BAR_THUMB_PRESSED, ACCENT)
        setColor(SCROLL_BAR_TRACK, Color.TRANSPARENT)
        setColor(HIGHLIGHTED_DELIMITERS_UNDERLINE, ACCENT)
        setColor(STICKY_SCROLL_DIVIDER, BORDER)
        setColor(TEXT_ACTION_WINDOW_BACKGROUND, WIDGET)
        setColor(TEXT_ACTION_WINDOW_ICON_COLOR, TEXT)
        setColor(COMPLETION_WND_CORNER, 0xFF454545.toInt())
        // Build errors and warnings: the theme's error and warning colors (VS Code squiggles).
        setColor(PROBLEM_ERROR, 0xFFF85149.toInt())
        setColor(PROBLEM_WARNING, 0xFFCCA700.toInt())
    }

    private companion object {
        const val ACCENT = 0xFF0078D4.toInt()
        const val WIDGET = 0xFF202020.toInt()
        const val TEXT = 0xFFCCCCCC.toInt()
        const val BORDER = 0xFF2B2B2B.toInt()
    }
}
