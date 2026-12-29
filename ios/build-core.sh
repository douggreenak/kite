#!/bin/bash
# Builds the shared Kotlin code for whichever kind of device Xcode is building.
set -euo pipefail
cd "$(dirname "$0")/.."
[ "${PLATFORM_NAME:-iphonesimulator}" = iphoneos ] && T=IosArm64 D=iosArm64 || { T=IosSimulatorArm64; D=iosSimulatorArm64; [ "$(uname -m)" = arm64 ] || { T=IosX64; D=iosX64; }; }
export KITE_CORE_ONLY=1
[ -n "${JAVA_HOME:-}" ] || export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
# Xcode's build settings confuse Gradle, so start clean.
env -i HOME="$HOME" PATH="$PATH" JAVA_HOME="$JAVA_HOME" KITE_CORE_ONLY=1 ./gradlew ":core:linkReleaseFramework$T" --console=plain -q
mkdir -p ios/Generated && rsync -a --delete "core/build/bin/$D/releaseFramework/KiteCore.framework" ios/Generated/
