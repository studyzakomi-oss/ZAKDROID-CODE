# Report: Remote Control branch

Branch `feature/remote-control`, from the default branch `ccr-4bd770f7-cls19j` (`72587a9`). One commit per phase. Every judgment call is recorded in [`DECISIONS-remote-control.md`](DECISIONS-remote-control.md) (27 entries); the main ones are summarized at the end.

## Changes per phase

### Phase 1: build, bugs, release signing (`8b9f5c7`)
- The build, unit tests and lint were already green; lint reports no issues (the only warnings say newer library versions exist).
- **O12 fixed:** closing a terminal tab that had never been shown called `kill(0)`, which signals the app's own process group. `TerminalSessionManager.close` now skips sessions without a pid. Files: `terminal/.../TerminalSessionManager.kt`; the Termux `finishIfRunning()` has the same guard (Phase 5).
- **O13 fixed:** tapping Run twice quickly started the program twice. Files: `app/.../ui/editor/EditorViewModel.kt`.
- **O1/O2 (signing):** when the four signing secrets exist, CI now publishes the signed, non-debuggable release APK (also for pre-releases) and checks with `aapt2` that it is not debuggable. Without secrets, a pre-release falls back to the debug APK with a warning, and a final tag fails. Files: `.github/workflows/android.yml`, `docs/RELEASING.md` (owner steps), `docs/BUGS_AND_FIXES.md` (section B5).
- No key was created and no secret was read or written.

### Phase 2: Focus Run (`4d8b919`)
- Maximize/Restore button on the Panel, draggable splitter, height remembered per orientation, setting "On Run: maximize the terminal" (default on), Back / Restore / Ctrl+J return to the editor while the program keeps running, palette commands Toggle Maximized Panel, Focus Terminal, Focus Editor (and Toggle Maximize on Run).
- Files: `core/.../settings/AppSettings.kt`, `SettingsRepository.kt`, `app/.../ui/workbench/WorkbenchScreen.kt`, `app/.../ui/terminal/TerminalPanel.kt`, `terminal/.../ExtraKeysState.kt`, `SettingsScreen.kt`, EN/AR strings, `core/src/test/.../ProcessTreeTest.kt` (flaky zombie check made robust, decision 8).

### Phase 3: Run in the editor title bar (`73f2f37`)
- Run removed from the Activity Bar. A Run button at the end of the editor tab row, only for C, C++ and Python, with a busy state; long-press stops; an arrow opens "Run on this device" and, once a Runner is connected, "Run on second screen". F5 and the palette entry stay; "Stop Running Program" was added.
- Files: `app/.../ui/editor/EditorArea.kt` (`RunButtonState`, `RunActions`), `EditorViewModel.kt`, `ActivityBar.kt`, `WorkbenchScreen.kt`, `TerminalSessionManager.kt` (`stop`), smoke tests (`SmokeTest.kt`, `SmokeSupport.kt`: F5 key helper), EN/AR strings.

### Phase 4: one theme, "zakomi Dark" (`798deef`)
- VS Code Dark Modern palette for the workbench; Dark Modern / Dark+ token colors for the editor; VS Code's ANSI colors for the terminal; the logo keeps the brand navy.
- Stored `Light` / `NavyDark` (any old value) loads as zakomi Dark and is rewritten; unit test `core/src/test/.../settings/ThemeMigrationTest.kt`.
- Files: `core/.../designsystem/*` (`WorkbenchColors.kt`, `ZakdroidTheme.kt`, `BrandColors.kt`), `ThemeId`, `AppViewModel.kt`, `TerminalPalette.kt`, `TextMateSetup.kt`, `ZakdroidColorScheme.kt`, `StatusBar.kt`, `editor/src/main/assets/textmate/themes/zakomi-dark.json`, `colors.xml`, `themes.xml`, `scripts/check_contrast.py`, `docs/CONTRAST.md` (45 color pairs, all pass), CHANGELOG "Changed".

### Phase 5: Remote Control
- **New module `:remote`** (Android library, Hilt; depends on `:terminal` only):
  - `protocol/Frame.kt`, `Messages.kt`: length-prefixed binary frames with a type byte, per-type size caps, strict decoders.
  - `pairing/PairingAuthority.kt` (single-use 128-bit token and 8-character code, 2-minute expiry, 3 wrong tries renew), `Fingerprints.kt` (SHA-256 fingerprints, 5 comparison words), `PairingUri.kt` (QR payload).
  - `net/Tls.kt` (TLS 1.3 only, client certificate required, fingerprint pinning), `FrameConnection.kt`, `Link.kt` (keep-alive, idle and pairing timeouts, error mapping), `RunnerEndpoint.kt`, `CoderEndpoint.kt` (handshake state machines, one Developer at a time, input rate limit), `TrustStore.kt`, `SingleKeyManager.kt`.
  - `android/KeystoreIdentity.kt` (EC P-256 in the Android Keystore), `PrefsTrustStore.kt`, `RemoteDevices.kt`, `Discovery.kt` (NSD `_zakdroid._tcp`, multicast lock only while searching), `LocalAddress.kt`, `QrCode.kt` (ZXing core), `RemoteCoder.kt` (app-wide Developer; mirrors Run sessions), `RunnerSession.kt`, `RemoteConfig.kt`.
- **Termux hook** (`third_party/termux/.../TerminalSession.java`, marked `// zakdroid:`): output listener, size override, display-only session; listed in `third_party/termux/README.md`, `NOTICE`, `THIRD_PARTY_LICENSES.md`, About screen.
- `:terminal`: `TerminalSessionManager.mirror / resizeMirror / writeToMirror / stopMirror` (Run sessions only), `DisplayTerminal.kt`, `DisplayTerminalPane` (same touch key row and pinch zoom as the normal terminal).
- `:app`: `ui/remote/RunnerScreen.kt` (full-screen terminal, top bar with state, the Developer's name and Exit; QR code, code, address, fingerprint and countdown while waiting; portrait and landscape layouts), `ConnectRunnerScreen.kt` (scan, manual entry, found and paired Runners), `RemoteCommon.kt` (error texts, word comparison, local-network permission card), `RemoteViewModels.kt`, `di/RemoteModule.kt` (`BuildConfig.REMOTE_CONTROL = true`, versionCode); `AppRoot.kt` (Runner mode replaces the workbench, so no toolchain is needed), Settings → Remote Control (Runner mode, Connect, paired devices with remove), `EditorViewModel.runActive(RunPlace)`, Run's "Run on second screen", palette commands, snackbars; 62 new EN + AR strings.
- Permissions: `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `CAMERA` (asked only when scanning starts, by the scanner), `ACCESS_LOCAL_NETWORK` (asked at runtime with an explanation on Android 17+). `INTERNET` was already present. No foreground service type was added.
- Libraries (Apache-2.0): ZXing core 3.5.4, ZXing Android Embedded 4.3.0. Added to `THIRD_PARTY_LICENSES.md`, `NOTICE`, `app/src/main/assets/licenses/ZXing-NOTICE.txt` (license text: `Apache-2.0.txt`) and the About screen.
- Docs: `docs/REMOTE_CONTROL.md` (user guide EN + AR, design, protocol, threat model, two-device checklist), `docs/ARCHITECTURE.md`, `CHANGELOG.md` "Added".

## What was verified, and how

- After every phase: `./gradlew assembleFullDebug assembleFullDebugAndroidTest testFullDebugUnitTest testDebugUnitTest :app:lintFullDebug` passed (lint: 0 errors, only "newer version available" warnings, the same as before the branch), plus `python3 scripts/check_contrast.py` (45 pairs, 0 failing). Phase 5 also: `:remote:lintDebug` (no findings besides newer versions) and `:app:assembleFullRelease` (R8).
- New unit tests, all passing:
  - `ThemeMigrationTest` (Phase 4).
  - `remote/src/test/.../ProtocolTest.kt`: encode/decode of every message, oversized frame rejected before allocation, malformed payloads, UTF-8 cutting, QR payload, comparison words.
  - `PairingAuthorityTest.kt`: token cannot be used twice, expired token refused, three wrong codes regenerate, code normalization, token and code consumed together.
  - `LoopbackTest.kt` (TLS 1.3 on 127.0.0.1, in-memory test certificates): OUTPUT, INPUT, RESIZE and EXIT arrive; large output is split; version mismatch refused on both sides; token used once; replayed token refused; wrong token refused; unpaired client rejected; Developer refuses a Runner with another certificate; manual code shows the same words and pairs after both confirm; declining closes both; trusted reconnect; unexpected frame closes the connection; input flood dropped.
- The merged manifest was checked for the permissions above and for `uses-feature camera required=false`.

## What was NOT verified

- **No device or emulator run.** This container has no `/dev/kvm`, so the emulator smoke tests (`app/src/androidTest`) were only compiled, not run; CI runs them.
- **The two-device test** (two tablets, or phone + tablet) was not done: QR scanning with a real camera, mDNS discovery, the Android Keystore key in TLS, the Runner's layout on the Honor Pad 10 and on small phones in portrait and landscape, RTL, the local-network permission on Android 17, screen lock closing the connection. Use the checklist in `docs/REMOTE_CONTROL.md`.
- Focus Run and the new Run button were not tried on a device (phone/tablet, portrait/landscape, RTL); the smoke tests cover the Run button's presence and F5.
- The signed release path in CI cannot run until the owner adds the secrets.

## Steps only the owner can do

1. **Create the signing key** (keep it outside the repository) and **back it up** in two safe places. Losing it means users must uninstall to update. See `docs/RELEASING.md`.
2. **Add the four repository secrets** named in `docs/RELEASING.md`: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
3. **One last uninstall** when switching testers from the old debug-signed download to the stable key: first export projects (they live in app storage), then uninstall, then install the signed build. After that, updates install over each other.
4. Run the two-device checklist in `docs/REMOTE_CONTROL.md` and report anything that fails.

## Main decisions (full list in DECISIONS-remote-control.md)

- Release: a final tag without signing secrets fails instead of publishing unsigned APKs; pre-releases use the signed build when secrets exist (2, 3).
- Focus Run: Ctrl+J is owned by the workbench, also in the terminal; the editor stays composed at zero height while maximized; the splitter height is saved once per drag (4–6).
- Run: a tap while running starts another run (as in VS Code); Stop is the long-press, the arrow menu or the palette; opening a file restores a maximized Panel (9, 10).
- Theme: one `ThemeId` entry kept for migration; accent text uses `#4DAAFC`, line numbers `#8E8E8E` and find matches `#623315` to pass the contrast check (12–14).
- Remote Control: manual pairing uses commit-then-reveal comparison words; token and code are consumed together; the QR code carries only an IPv4 literal; with a Runner connected, Run goes to the Runner by default; Runner mode replaces the workbench and keeps the screen on; timeouts and rate limits as listed; the key lives only in the Android Keystore; screens and strings live in `:app` (16–27).
