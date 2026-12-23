# Personal bundled Android build

The personal 1.0.66-bundled APK includes the base game and Memoria from the
verified local FF9 archive. Moguri is absent from this payload. The engine and
launcher include upstream v1.0.66 (4a1a871), including the recent battle and
world-map read-ahead changes. The native runtime was rebuilt for API 29.

The game ZIP is compressed losslessly with Zstandard and split into 64 MiB APK
assets. It uses a 512 MiB history window during extraction. The game data
occupies 8.89 GB after extraction. Initial setup checks available storage and
requires about 9.6 GB free after APK installation, including working space.

On a fresh installation, the launcher starts a foreground game-setup job.
Progress and Pause are available from Game files and its notification. Continue
reuses verified files following an interruption. The complete archive and every
file are checked before an atomic move makes the game ready. Existing game
folders, saves, mods and settings are preserved. The installer automatically
runs only when the game folder is empty.

## Replace the large APK after setup

Install the full `ff9-recomp-android-release.apk` first and wait until game setup
finishes. Then install `ff9-recomp-android-runtime.apk` as an update. Both use
package `com.ff9recomp`, version code 131 and the same signing key. Android
replaces the installed APK while retaining the extracted game folder, saves,
mods and settings. Do not uninstall the app between these steps. The runtime
update contains no bundled game assets and requires an existing game folder.

The full APK is about 4.03 GB and the runtime update about 50 MB. Updating frees
roughly 4 GB of installed APK space. The extracted game remains about 8.89 GB.
Downloaded copies of either APK can be deleted separately after installation.

## Build

The existing Linux-compatible runtime build scripts remain available. The
bundled packaging entry point reuses their staged runtime by default.

```sh
bash tools/build_bundled_apk.sh
# Rebuild the engine and native runtime as well when their source has changed.
bash tools/build_bundled_apk.sh --rebuild-runtime
```

Use the original signing key through the upstream release-key configuration or
`FF9_BUNDLED_KEYSTORE` and its corresponding `FF9_BUNDLED_*` password and alias
variables. The local Android debug key is used when no upstream key is configured.
The verifier compares the certificate with the previous personal download.
The wrapper selects Lint 8.13.2 independently of the Android Gradle plugin so
it can read the existing Steam dependency's Kotlin metadata.

On this build machine the previous APK used the root account's Android debug
key, so the wrapper is run under that account with the existing SDK, Java 17 and
Gradle cache. The key stays in its existing location.

The verified source archive and compression report live under `out/`, outside
Git. `tools/stage_bundled_game.py` creates the payload assets and per-file
manifest. `tools/verify_bundled_apk.py` checks the APK signature, classic ZIP
format, alignment, complete payload, package/version and staged native runtime.

After verification, the wrapper atomically replaces
`artifacts/ff9-recomp-android-release.apk` and
`artifacts/ff9-recomp-android-runtime.apk`, which are the download site's stable
symlink targets. Each package is independently verified before publication.
Game data and personal APKs stay outside Git.

## Extraction regression checks

```sh
mkdir -p out/bundled-build/test-classes
javac -d out/bundled-build/test-classes \
  android/app/src/main/java/com/ff9recomp/BundleFiles.java \
  tools/tests/BundleFilesTest.java
java -cp out/bundled-build/test-classes com.ff9recomp.BundleFilesTest \
  out/bundled-build/tests
```

These checks cover file integrity, safe paths, interrupted setup, resumption,
missing files, unexpected files and retention of an existing file on failure.

## Local verification

The bundled extraction path was exercised on the S26 with the previous runtime
and installed all 1,578 files successfully. The v1.0.66 bundled APK is checked
on the build machine for payload integrity, signing identity, ZIP format,
alignment and matching staged runtime. It is not retested on the S26.

The S26's existing production installation was updated from 1.0.60 directly to
1.0.66-runtime using `adb install -r`. Its game-file inventory, Memoria/launcher
INI files and persistent-save checksums were identical before and after the
update. Existing MoguriMain and 4K Video Pack folders were retained. Settings
and saves were backed up locally under `out/bundled-build/` before updating.
The new runtime has not been gameplay-tested during this update.
