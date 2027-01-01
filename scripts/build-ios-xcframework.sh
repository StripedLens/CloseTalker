#!/usr/bin/env bash
set -euo pipefail

# Builds Shared.xcframework via Gradle and copies it into iosApp/Frameworks/.
# Intended to run as an Xcode scheme pre-action or standalone pre-build step
# outside Xcode's sandboxed user script build phases.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
IOS_DIR="${SRCROOT:-$ROOT_DIR/iosApp}"
BUILD_CONFIG="${CONFIGURATION:-${1:-Debug}}"

cd "$ROOT_DIR"

CONFIG_LOWER="debug"
GRADLE_TASK="assembleSharedDebugXCFramework"
if [ "$BUILD_CONFIG" = "Release" ] || [ "$BUILD_CONFIG" = "release" ]; then
  CONFIG_LOWER="release"
  GRADLE_TASK="assembleSharedReleaseXCFramework"
fi

OFFLINE_FLAG=""
if [ "${CLOSETALKER_OFFLINE_BUILD:-0}" = "1" ]; then
  OFFLINE_FLAG="--offline"
fi

./gradlew $OFFLINE_FLAG ":shared:${GRADLE_TASK}"
mkdir -p "$IOS_DIR/Frameworks"
rm -rf "$IOS_DIR/Frameworks/Shared.xcframework"
cp -R "$ROOT_DIR/shared/build/XCFrameworks/${CONFIG_LOWER}/Shared.xcframework" "$IOS_DIR/Frameworks/Shared.xcframework"
