# Releasing and signing

## What CI publishes (O1, O2)

| Signing secrets set? | Pre-release tag (`v0.2.0-alpha`) | Final tag (`v0.2.0`) |
|---|---|---|
| **Yes** (all four) | signed, R8-minified, **non-debuggable** release APKs | same |
| No | debug APKs (debuggable, CI's temporary debug key) + a warning | the release job **fails** on purpose |

- Release APKs are named `app-full-arm64-v8a-release.apk` and `app-full-universal-release.apk`.
  Without a key, Gradle names them `*-release-unsigned.apk`, and CI never publishes those.
- Before publishing, the release job runs `aapt2 dump badging` on each release APK and stops
  if it contains `application-debuggable`.
- Every release also contains `zakdroid-proot-source.tar.gz` (GPL source of PRoot/talloc) and `SHA256SUMS.txt`.

To publish: push a tag (`git tag v0.2.0-alpha && git push origin v0.2.0-alpha`), or run the
**Android CI** workflow by hand with `release_tag` set (CI then creates the tag on the built commit).

## Steps only the owner can do (by hand, once)

1. **Create the key** on your own computer (section below). Never in CI, never in the repository.
2. **Back it up** (two offline copies, password stored separately; section at the end).
3. **Add the four secrets** on GitHub (section below).
4. **Check** that the next CI run on any branch shows `signed:` for each release APK in the step
   "Report release signature".
5. **Publish** the first signed pre-release with a tag.
6. **Switch phones and tablets to the stable build, once.** The signed release build has the package
   name `tech.zakomi.zakdroid`; the old alpha downloads were debug builds named
   `tech.zakomi.zakdroid.debug`, signed with changing keys. On each device:
   1. In the old app, copy the projects you want to keep out of the app (Explorer → open a folder on
      shared storage and copy the files, or copy them from the terminal to `/sdcard`). Projects inside
      the app and the toolchain are deleted with the app.
   2. Uninstall the old app. (Because the package names differ, Android would also let both stay
      installed side by side; keep only one, so it is clear which app holds your files.)
   3. Install `app-full-arm64-v8a-release.apk` and install the toolchain again.
   From then on, every release installs over the previous one without uninstalling (O1 is closed).

## Create the release keystore (once, on your Debian machine)

Never commit the keystore, and never paste it into an issue or chat.

```bash
sudo apt-get install -y openjdk-21-jdk-headless        # provides keytool

mkdir -p ~/zakdroid-keys && chmod 700 ~/zakdroid-keys
cd ~/zakdroid-keys

keytool -genkeypair -v \
  -keystore zakdroid-release.jks \
  -storetype PKCS12 \
  -alias zakdroid \
  -keyalg RSA -keysize 4096 \
  -validity 10000 \
  -dname "CN=zakomi TECH, O=zakomi TECH, C=MR"
# keytool asks for the keystore password. With PKCS12 the key password is the same
# value; use it for both KEYSTORE_PASSWORD and KEY_PASSWORD.

# Check it
keytool -list -v -keystore zakdroid-release.jks -alias zakdroid | head -20

# Base64 without line breaks, for the GitHub secret
base64 -w 0 zakdroid-release.jks > zakdroid-release.jks.b64
```

## Add the secrets on GitHub
1. Open https://github.com/studyzakomi-oss/ZAKDROID-CODE → **Settings** →
   **Secrets and variables** → **Actions** → **New repository secret**.
2. Add four secrets:

   | Name | Value |
   |---|---|
   | `KEYSTORE_BASE64` | full contents of `zakdroid-release.jks.b64` (`cat zakdroid-release.jks.b64`, copy the single line) |
   | `KEYSTORE_PASSWORD` | the keystore password |
   | `KEY_ALIAS` | `zakdroid` |
   | `KEY_PASSWORD` | the key password (same as the keystore password for PKCS12) |
3. Delete the `.b64` file afterwards: `shred -u ~/zakdroid-keys/zakdroid-release.jks.b64`.
4. The next CI run's "Report release signature" step should show `signed:` for each release APK.

## ⚠️ Back up the keystore
Android only installs an update when it is signed with **the same key** as the
installed app. **If you lose `zakdroid-release.jks` or its password, nobody can ever
update installed copies of zakdroid-code**; users would have to uninstall (losing
their data) and install a differently signed app. F-Droid and other stores also
tie the app to this key.

- Keep at least two offline copies, e.g. an encrypted USB drive plus a password
  manager attachment, in different places.
- Store the password separately from the file.
- Test a restored copy once with `keytool -list -keystore <copy>`.
- If the key ever leaks, anyone could ship updates that look like yours. Treat it
  like a master password.
