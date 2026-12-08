# Changelog

All notable changes to zakdroid-code. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions are the app's `versionName`; each is published as a GitHub pre-release `vX.Y.Z-alpha`.
Bug IDs (D1, O4, …) refer to [`docs/BUGS_AND_FIXES.md`](docs/BUGS_AND_FIXES.md).

## [Unreleased]

## [0.1.9] - 2026-12-08
### Fixed
- **C/C++ programs looked frozen** when they printed a prompt without a newline and then read input (`printf("Enter: "); scanf(...)` or `cout << "Enter: "; cin >> x;`): the terminal stayed empty and the program silently waited. Cause: the toolchain is Alpine Linux with the musl C library, and musl does not flush a line-buffered stdout before reading stdin (glibc and Android's bionic do). Fix: every C/C++ Build links a small extra object from the app's own files whose constructor makes stdout unbuffered; your source file is not changed. C++ `cout` stays synced with stdio and tied to `cin`, so it is covered too. The build cache includes this object, so programs built by 0.1.8 are rebuilt once.

### Added
- Setting **"Show output immediately (unbuffered stdout)"** (Settings → Run, on by default), explained in English and Arabic. Turn it off to get musl's default buffering (faster for programs that print a lot).
- While a program runs and has printed nothing for 3 seconds, its terminal tab shows **"Running… (waiting for input?)"**, so you know to type.
- **Run Recent** (Ctrl+R, and in the Build menu and Command Palette): the last 20 files that were saved and run, newest first, from any folder. Picking one opens it (and its folder) and runs it, like the Termux `zc` tool.
- Emulator test: a C and a C++ program with a prompt without a newline must show the prompt before any input is sent; a diagnostic run with the setting off records whether musl buffering is the cause.

## [0.1.8] - 2026-12-08
### Added
- **Build and Run as separate buttons** (like Code::Blocks): a hammer **Build** button next to **Run** in the editor title bar. Build compiles only and shows "Build succeeded" or the errors; Python Build is a syntax check (`python3 -m py_compile`). Run builds first when the program is missing or out of date, and does not run when the build fails. Shortcuts: Ctrl+F9 Build, Ctrl+F10 Run, F5 Build and Run; also in the Command Palette and the new **Build** menu.
- **Problems list:** clang/gcc errors, warnings and linker errors, and Python errors, are parsed into a list (file, line, message) next to the Terminal tab. Tapping one opens the file at that line. Error and warning lines are underlined in the editor.
- **Run timings** in Settings → About (and the diagnostics report): staging, PRoot start, compile, link and program start for each Build and Run.
- **Remote Control: Swap roles.** Either paired device can swap Developer and Runner; the other confirms, the trusted pairing is reused (no new QR) and the connection is re-established in the new direction. Blocked, with an Install toolchain button, when the new Developer has no toolchain. Protocol version 2.

### Changed
- **Run is much faster on repeat runs:** the binary is cached by a SHA-256 of the source, its local headers, the compiler, the flags and the toolchain version, so an unchanged file starts without starting PRoot to compile. The build and run scripts no longer start helper processes (`date`, `cut`, `awk`) under PRoot, and the build output lives in a persistent folder instead of being recreated on every Run.
- Remote Control: the role "Coder" is now called **Developer** everywhere (English and Arabic UI, docs).

## [0.1.7] - 2026-12-07
### Added
- **Pick up where you left off:** on start the app reopens the last folder, its tabs in the same order, and the active file at the same cursor and scroll position. If Android revoked access to a folder, one message offers a "Grant access" button that opens the folder picker at that folder.
- **Menu bar** (File: New File, Open Folder, Save, Save All, Close Editor; Edit: Undo, Redo, Cut, Copy, Paste, Find, Replace) and a **Save** button next to Run while the file has unsaved changes. With a hardware keyboard, Ctrl+C/X/V/A/Z/Y (and Ctrl+Shift+Z) work in the editor; in the terminal Ctrl+C still interrupts the program.
- **Remote Control** (Settings → Remote Control; guide in `docs/REMOTE_CONTROL.md`): show a program's terminal on a second device, such as a tablet next to your phone. The program runs on the phone (the Developer); only its terminal travels, over TLS 1.3 on the local network. The second device turns on "Use this device as a Runner" and shows a QR code; the Developer scans it (or enters IP, port and code, then both screens compare five words). The Runner's keyboard types into the program and the terminal takes the Runner's size. Paired devices are remembered and can be removed. The Runner needs no toolchain. Run's arrow menu gains "Run on second screen", and the Command Palette gains Connect, Disconnect and Run on Second Screen.
- **Focus Run**: the terminal Panel has a Maximize/Restore button (VS Code's "Maximize Panel Size"). The new setting "On Run: maximize the terminal" (on by default) opens the terminal at full height when you tap Run; Back, Restore or Ctrl+J returns to the editor while the program keeps running. The splitter height is remembered separately for portrait and landscape. New commands: Toggle Maximized Panel, Focus Terminal, Focus Editor.
- VS Code essentials (milestone V1; full comparison in `docs/VSCODE_COMPARISON.md`):
  - **Command Palette** (Ctrl+Shift+P, F1), **Quick Open** (Ctrl+P), **Go to Line** (Ctrl+G) and **Go to Symbol in File** (Ctrl+Shift+O) in one picker; type `>`, `:` or `@` to switch.
  - **Search view**: find in all files of the folder, with match case, whole word and regular expressions. Unsaved text of open editors is searched as shown.
  - Line commands: toggle comment (Ctrl+/), move line (Alt+↑/↓), copy line (Shift+Alt+↑/↓), delete line (Ctrl+Shift+K). Also in the editor's new ⋮ menu.
  - Tab menu (long-press): close others, close following, close saved, close all, copy path. Reopen closed editor (Ctrl+Shift+T).
  - Settings: auto save, trim trailing whitespace, insert final newline, render whitespace, line numbers, sticky scroll.
  - Status Bar: selection count, tab size, and tapping the position opens Go to Line. Font zoom with Ctrl+=, Ctrl+- and Ctrl+0. Ctrl+H opens find with replace.
- Emulator smoke tests in CI (S3, O3). They cover launch, the editor and saving, the terminal, running C and Python, and English and Arabic messages. Crash and ANR detection, screenshots and logs on failure. See `docs/S3_EMULATOR_TESTS.md`.
- Open-source project files: `CONTRIBUTING.md`, `CODE_OF_CONDUCT.md`, `SECURITY.md`, this changelog, and issue and pull request templates (O11).

### Changed
- The Light and Navy Dark themes were replaced by one dark theme. "zakomi Dark" uses VS Code's Dark Modern palette for the workbench, editor syntax colors (Dark Modern / Dark+ tokens), terminal (VS Code's ANSI colors), splash and dialogs. A stored old theme setting loads as zakomi Dark. The theme picker and the "Toggle Light/Dark Theme" command were removed.
- **Run moved to the editor title bar**, at the end of the tab row as in VS Code. It shows only for files that can run (C, C++, Python), spins while a run is in progress, and a long-press stops the program. A small arrow next to it opens "Run on this device" (and "Run on second screen" when a Runner is connected). F5 and the Command Palette entry stay; the palette also gained "Stop Running Program". The Activity Bar no longer has a Run item.

### Fixed
- Opened folders had to be picked again after a restart: the app never reopened the last folder, a folder whose access check failed was removed from Recent (and its grant released), and saving tabs during a slow restore could overwrite the saved list with a partial one. Cursor positions were saved as 0:0.
- Closing a terminal tab that had never been shown could signal the app's own processes (O12).
- Pressing Run twice quickly could start the program twice (O13).
- Releases: when the signing secrets are set, the public download is the signed, non-debuggable release build, also for pre-releases; CI checks that it is not debuggable (O2). Owner steps in `docs/RELEASING.md`.

### Removed
- Two unused Python wheel files (16 MB) that had been committed by mistake.

## [0.1.6] - 2026-11-06
### Fixed
- A file no longer stays "unsaved" after undoing back to the saved text (O7).
- Editor, Explorer and toolchain error messages are now translated, so the Arabic UI shows them in Arabic. Each installer error kind now has a one-line explanation (O8).
### Changed
- Android Gradle Plugin 9.5.1; CI actions moved to their current Node 24 versions, and Gradle caching uses the open-source provider (O9).
- The release job retries a failed artifact download once (O10).

## [0.1.5] - 2026-11-06
### Fixed
- Running a file from a storage folder could compile a stale copy (O4).
- Possible crash when the terminal keep-alive service could not start in the foreground (O5).
- Repair/Reinstall now close running terminals first and ask for confirmation (O6).
### Added
- Phase 1 audit documents: audit report, bugs and fixes, development roadmap.

## [0.1.4] - 2026-10-30
### Fixed
- The app closed when tapping Run or opening the terminal (D3).

## [0.1.3] - 2026-10-30
### Fixed
- Toolchain install failed with "DNS: transient error". The mirror is now resolved once and pinned during the install, with retries (D2).

## [0.1.2] - 2026-10-30
### Added
- Terminal sessions stay alive in the background (foreground service), plus battery-optimization guidance.
- Download section in the README (EN + AR).
### Changed
- Direction: the app runs entirely on the device; remote server mode was dropped.

## [0.1.1] - 2026-10-29
### Fixed
- Toolchain install failed with "Unable to lock database": orphaned guest processes are now killed (D1). Closing a terminal tab kills its whole process tree (D4).
### Added
- Single-installer guarantee, a "Stopping" state while a cancelled install cleans up, and an installer log in Copy diagnostics.

## [0.1.0] - 2026-10-29
### Added
- First alpha (Phase 1):
  - workbench, Explorer, code editor with highlighting, tabs, terminal, and one-tap Run for C, C++ and Python;
  - Alpine + PRoot toolchain installer;
  - two themes;
  - English and Arabic.
- ABI-split APKs, release pipeline, diagnostics.

[Unreleased]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/compare/v0.1.6-alpha...HEAD
[0.1.6]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.6-alpha
[0.1.5]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.5-alpha
[0.1.4]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.4-alpha
[0.1.3]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.3-alpha
[0.1.2]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.2-alpha
[0.1.1]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.1-alpha
[0.1.0]: https://github.com/studyzakomi-oss/ZAKDROID-CODE/releases/tag/v0.1.0-alpha
