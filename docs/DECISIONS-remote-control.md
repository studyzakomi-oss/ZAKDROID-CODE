# Decisions taken without asking (remote-control branch)

The task asked to work without questions and to record every judgment call here.
Each decision names the safer / easier-to-undo option that was chosen.

| # | Phase | Decision | Why | How to undo |
|---|---|---|---|---|
| 1 | all | Work on the branch `feature/remote-control`, created from the default branch `ccr-4bd770f7-cls19j` (commit `72587a9`). | Named in the task. | Delete the branch. |
| 2 | 1 | A final (non-dash) release tag without the signing secrets now **fails** the release job instead of publishing `*-release-unsigned.apk` files. | Unsigned APKs cannot be installed, so publishing them only confuses users. Pre-release tags still fall back to the debug APKs with a warning, so alpha publishing keeps working before the key exists. | Restore the old `else` branch in `android.yml`. |
| 3 | 1 | When the secrets exist, pre-releases also ship the signed release build (not the debug build). | O2: the debuggable build must not be the public download. | `android.yml`, "Collect assets". |
