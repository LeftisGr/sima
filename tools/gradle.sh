#!/bin/sh
# Runs Gradle with the local toolchain and a short build folder (see build.gradle.kts).
# Override SIMA_JDK, SIMA_SDK and SIMA_BUILD on another machine.
set -e
cd "$(dirname "$0")/.."
win() { cygpath -m "$1" 2>/dev/null || echo "$1"; }
export JAVA_HOME="$(win "${SIMA_JDK:-$HOME/dev/jdk}")"
export ANDROID_HOME="$(win "${SIMA_SDK:-$HOME/dev-tools/android-sdk}")"
SIMA_BUILD="${SIMA_BUILD:-$HOME/.sima-build}"
mkdir -p "$SIMA_BUILD"
exec ./gradlew --project-cache-dir "$(win "$SIMA_BUILD")/cache" "-PsimaBuildRoot=$(win "$SIMA_BUILD")" --console=plain "$@"
