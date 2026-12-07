# Decisions taken without asking (remote-control branch)

The task asked to work without questions and to record every judgment call here.
Each decision names the safer / easier-to-undo option that was chosen.

| # | Phase | Decision | Why | How to undo |
|---|---|---|---|---|
| 1 | all | Work on the branch `feature/remote-control`, created from the default branch `ccr-4bd770f7-cls19j` (commit `72587a9`). | Named in the task. | Delete the branch. |
| 2 | 1 | A final (non-dash) release tag without the signing secrets now **fails** the release job instead of publishing `*-release-unsigned.apk` files. | Unsigned APKs cannot be installed, so publishing them only confuses users. Pre-release tags still fall back to the debug APKs with a warning, so alpha publishing keeps working before the key exists. | Restore the old `else` branch in `android.yml`. |
| 3 | 1 | When the secrets exist, pre-releases also ship the signed release build (not the debug build). | O2: the debuggable build must not be the public download. | `android.yml`, "Collect assets". |
| 4 | 2 | Ctrl+J is taken by the workbench in every focus, also in the terminal (where it would send a line feed, ^J). While maximized it restores the editor; otherwise it toggles the Panel, as in VS Code. | The task requires Ctrl+J to leave the maximized terminal, which has keyboard focus at that moment. Programs read Enter as ^M, so ^J is rarely needed. | Remove the `KEYCODE_J` line in `WorkbenchScreen`. |
| 5 | 2 | While maximized, the editor stays in the composition with zero height instead of being removed. | Keeps the editor view, cursor and undo history; restoring is instant. | — |
| 6 | 2 | The splitter height is written to settings only when a drag ends (one write per drag). Defaults: 320 dp portrait, 200 dp landscape; always clamped to 120 dp … 80 % of the editor area. | DataStore writes on every drag event would be wasteful. | `AppSettings` defaults. |
| 7 | 2 | The Panel's "hide" button became an ✕ (VS Code), because the chevrons now mean Maximize (˄) / Restore (˅). | Matches VS Code; avoids two chevrons with different meanings. | `TerminalPanel.kt`. |
| 8 | 2 | `ProcessTreeTest` failed once in this container: it looked for killed children in `/proc` 200 ms after SIGKILL, when they can still be zombies waiting to be reaped. The test now waits up to 5 s and counts a zombie as dead. | The test checks the same thing (the children are killed); only the timing assumption was fragile. | — |
| 9 | 3 | Tapping Run while a program is running starts another run (as VS Code does); Stop is the long-press, the dropdown entry, or the palette command. Stop kills the program's process tree but keeps its terminal tab and output. | Keeps tap = run predictable; stopping never loses output. | `RunActions` in `EditorArea.kt`. |
| 10 | 3 | Opening or switching a file, or opening another folder, restores a maximized Panel. | Same as VS Code; otherwise a newly opened file would be hidden behind the terminal (and the emulator test that runs C, then Python, would not find the Run button). | `WorkbenchScreen`, the `snapshotFlow` effect. |
| 11 | 3 | The smoke test for the localized "cannot run" message now presses F5, because plain-text files no longer show a Run button. It also checks that the button is absent there and at launch, and present for `main.c`. | The test keeps checking the same messages in English and Arabic. | `SmokeTest.kt`. |
