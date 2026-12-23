#!/usr/bin/env bash
# Build both personal packages and publish only verified APKs. Game data stays outside Git.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
export JAVA_HOME="${JAVA_HOME:-/home/user/jdk-17}"
mkdir -p out/bundled-build artifacts
baseline=out/bundled-build/ff9-before-bundled.apk
if [[ ! -f "$baseline" ]]; then
    cp artifacts/ff9-recomp-android-release.apk "$baseline"
fi
python3 tools/stage_bundled_game.py
if [[ "${1:-}" == --rebuild-runtime || ! -f build/apk/assets/runtime.zip ]]; then
    FF9_SKIP_GRADLE=1 bash tools/build_apk.sh
fi
for kind in runtime full; do
    extra=()
    verify=()
    stable=artifacts/ff9-recomp-android-release.apk
    if [[ "$kind" == runtime ]]; then
        extra+=(-PruntimeOnly)
        verify+=(--runtime-only)
        stable=artifacts/ff9-recomp-android-runtime.apk
    fi
    # Start the small package with a new ZIP so removed assets leave no large holes.
    if [[ "$kind" == runtime ]]; then rm -f android/app/build/outputs/apk/release/app-release.apk; fi
    (cd android && ./gradlew --no-daemon --max-workers=2 :app:assembleRelease :app:lintRelease -Pandroid.experimental.lint.version=8.13.2 "${extra[@]}" -Dorg.gradle.jvmargs="-Xmx1536m -Dfile.encoding=UTF-8")
    candidate=android/app/build/outputs/apk/release/app-release.apk
    python3 tools/verify_bundled_apk.py "$candidate" "${verify[@]}" --report "out/bundled-build/${kind}-verification.json"
    cp "$candidate" "${stable}.partial"
    mv "${stable}.partial" "$stable"
    sha256sum "$stable" > "${stable}.sha256"
    echo "Verified $kind APK: $PWD/$stable"
done
