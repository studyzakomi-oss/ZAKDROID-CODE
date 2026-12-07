package tech.zakomi.zakdroid.core.settings

/** Built-in themes. [storageKey] is persisted, so it must never change. */
enum class ThemeId(val storageKey: String, val textMateThemeName: String) {
    NavyDark("navy-dark", "zakomi-navy-dark"),
    Light("light", "zakomi-light");

    companion object {
        fun fromStorageKey(key: String?): ThemeId = entries.firstOrNull { it.storageKey == key } ?: NavyDark
    }
}

/** When edited files are written to disk on their own. [storageKey] is persisted, so it must never change. */
enum class AutoSave(val storageKey: String) {
    Off("off"),
    AfterDelay("afterDelay");

    companion object {
        fun fromStorageKey(key: String?): AutoSave = entries.firstOrNull { it.storageKey == key } ?: Off
    }
}

data class AppSettings(
    val theme: ThemeId = ThemeId.NavyDark,
    val editorFontSizeSp: Int = DEFAULT_EDITOR_FONT_SIZE,
    val ligatures: Boolean = true,
    val wordWrap: Boolean = false,
    val tabSize: Int = 4,
    val lineNumbers: Boolean = true,
    val showWhitespace: Boolean = false,
    val stickyScroll: Boolean = true,
    val autoSave: AutoSave = AutoSave.Off,
    val trimTrailingWhitespace: Boolean = false,
    val insertFinalNewline: Boolean = false,
    val terminalFontSizeSp: Int = DEFAULT_TERMINAL_FONT_SIZE,
    /** Height of the bottom Panel in dp, remembered separately for portrait and landscape. */
    val panelHeightPortraitDp: Int = DEFAULT_PANEL_HEIGHT_PORTRAIT,
    val panelHeightLandscapeDp: Int = DEFAULT_PANEL_HEIGHT_LANDSCAPE,
    /** "On Run: maximize the terminal": Run shows the terminal at full height (Focus Run). */
    val maximizeTerminalOnRun: Boolean = true,
) {
    companion object {
        const val DEFAULT_EDITOR_FONT_SIZE = 14
        const val DEFAULT_TERMINAL_FONT_SIZE = 13
        const val DEFAULT_PANEL_HEIGHT_PORTRAIT = 320
        const val DEFAULT_PANEL_HEIGHT_LANDSCAPE = 200
        /** Smallest Panel height in dp; the largest is a share of the editor area (see the workbench). */
        const val MIN_PANEL_HEIGHT = 120
        const val MAX_STORED_PANEL_HEIGHT = 4000
        val FONT_SIZE_RANGE = 8..32
        val TAB_SIZES = listOf(2, 4, 8)

        /** Quiet time after the last edit before an auto save. */
        const val AUTO_SAVE_DELAY_MS = 1_000L
    }
}
