#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds and signs the version that is checked out: tools/release.sh keystore.jks
# Asks for the password of the keystore and does not store it anywhere.
set -eu
[ $# -eq 1 ] || { echo "usage: $0 keystore.jks"; exit 2; }
keystore=$(realpath "$1")
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-$(sed -n 's/^sdk\.dir=//p' local.properties)}
tools="$sdk/build-tools/36.0.0"
version=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts)

# F-Droid builds the tagged commit again and compares, so the APK has to come from exactly that commit.
[ -z "$(git status --porcelain)" ] || { echo "There are uncommitted changes."; exit 1; }
[ "$(git describe --tags --exact-match 2>/dev/null)" = "v$version" ] || { echo "This commit has no tag v$version."; exit 1; }

# Two steps, because all of it at once needs a lot of memory.
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew --no-build-cache :app:clean :app:assembleRelease

unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
apk="app/build/ShareToText-$version.apk"
permissions=$("$tools/aapt2" dump permissions "$unsigned")
case $permissions in
    *permission*) echo "The app must not ask for any permissions: $permissions"; exit 1 ;;
esac
# Both options keep the files inside the APK exactly as they were built, otherwise F-Droid's comparison fails.
# Only Android 6 and older need the v1 scheme.
"$tools/apksigner" sign --ks "$keystore" --alignment-preserved true --v1-signing-enabled false --out "$apk" "$unsigned"
"$tools/apksigner" verify --print-certs "$apk"
sha256sum "$apk"
