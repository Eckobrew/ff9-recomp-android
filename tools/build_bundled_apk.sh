#!/usr/bin/env bash
# Build and publish the verified personal APK. The game archive remains outside Git.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
export JAVA_HOME="${JAVA_HOME:-/home/user/jdk-17}"
mkdir -p out/bundled-build
stable=artifacts/ff9-recomp-android-release.apk
mkdir -p artifacts
if [[ ! -f out/bundled-build/ff9-before-bundled.apk ]]; then
    cp "$stable" out/bundled-build/ff9-before-bundled.apk
fi
python3 tools/stage_bundled_game.py
if [[ "${1:-}" == --rebuild-runtime || ! -f build/apk/assets/runtime.zip ]]; then
    bash tools/build_apk.sh
fi
(cd android && ./gradlew --no-daemon --max-workers=2 :app:assembleRelease :app:lintRelease -Pandroid.experimental.lint.version=8.13.2 -Dorg.gradle.jvmargs="-Xmx1536m -Dfile.encoding=UTF-8")
candidate=android/app/build/outputs/apk/release/app-release.apk
python3 tools/verify_bundled_apk.py "$candidate"
cp "$candidate" "${stable}.partial"
mv "${stable}.partial" "$stable"
sha256sum "$stable" > "${stable}.sha256"
echo "Verified bundled APK: $PWD/$stable"
