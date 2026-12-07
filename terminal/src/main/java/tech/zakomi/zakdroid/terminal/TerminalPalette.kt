package tech.zakomi.zakdroid.terminal

import com.termux.terminal.TerminalColors
import java.util.Properties

/** The terminal's ANSI palette: VS Code's default dark terminal colors (Dark Modern / Dark+). */
object TerminalPalette {
    /** ANSI 0–15 as in VS Code's `terminal.ansi*` defaults for dark themes (MIT). */
    val ANSI = listOf(
        "#000000", "#CD3131", "#0DBC79", "#E5E510", "#2472C8", "#BC3FBC", "#11A8CD", "#E5E5E5",
        "#666666", "#F14C4C", "#23D18B", "#F5F543", "#3B8EEA", "#D670D6", "#29B8DB", "#E5E5E5",
    )

    /** Sets the default colors used by every terminal emulator created from now on. */
    fun apply(foreground: Int, background: Int, cursor: Int) {
        val props = Properties()
        ANSI.forEachIndexed { i, c -> props.setProperty("color$i", c) }
        props.setProperty("foreground", hex(foreground))
        props.setProperty("background", hex(background))
        props.setProperty("cursor", hex(cursor))
        TerminalColors.COLOR_SCHEME.updateWith(props)
    }

    private fun hex(argb: Int) = String.format("#%06X", argb and 0xFFFFFF)
}
