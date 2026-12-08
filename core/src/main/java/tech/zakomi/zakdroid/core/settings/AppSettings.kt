package tech.zakomi.zakdroid.core.settings

/**
 * The app's theme. Since the single "zakomi Dark" theme (based on VS Code's Dark Modern)
 * replaced the Light and Navy Dark themes, there is one entry. [storageKey] is persisted.
 */
enum class ThemeId(val storageKey: String, val textMateThemeName: String) {
    ZakomiDark("zakomi-dark", "zakomi-dark");

    companion object {
        /**
         * Every stored value maps to a known theme, so settings from older versions load:
         * the removed themes ("light", "navy-dark", also spelled "Light"/"NavyDark") become
         * [ZakomiDark], as do missing or unknown values.
         */
        fun fromStorageKey(key: String?): ThemeId = entries.firstOrNull { it.storageKey == key } ?: ZakomiDark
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
    val theme: ThemeId = ThemeId.ZakomiDark,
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
    /**
     * "Show output immediately (unbuffered stdout)": C and C++ programs are linked with the app's
     * unbuffered-stdout object, so prompts without a newline appear before the program reads input.
     */
    val unbufferedOutput: Boolean = true,
    /** Remote Control: this device shows another device's Run output full screen (off by default). */
    val runnerMode: Boolean = false,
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
