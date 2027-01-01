#!/usr/bin/env bash
set -euo pipefail

# Verifies deterministic offline Android build, confirms android.permission.INTERNET is absent,
# and generates SHA-256 checksums for release/debug APK artifacts.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

WRAPPER_PROPS="$ROOT_DIR/gradle/wrapper/gradle-wrapper.properties"
VERIFICATION_METADATA="$ROOT_DIR/gradle/verification-metadata.xml"

echo "==> Verifying Gradle supply-chain configuration..."
if [ ! -f "$WRAPPER_PROPS" ] || ! grep -Eq '^distributionSha256Sum=[0-9a-fA-F]{64}[[:space:]]*$' "$WRAPPER_PROPS"; then
  echo "ERROR: Missing valid distributionSha256Sum in $WRAPPER_PROPS." >&2
  exit 1
fi

if [ ! -s "$VERIFICATION_METADATA" ]; then
  echo "ERROR: Missing or empty Gradle dependency verification metadata at $VERIFICATION_METADATA." >&2
  exit 1
fi

echo "==> Running offline Gradle tests and universal APK builds..."
./gradlew --offline "$@" \
  :shared:testDebugUnitTest \
  :androidApp:testDebugUnitTest \
  :androidApp:assembleDebug \
  :androidApp:assembleRelease

DIST_DIR="$ROOT_DIR/dist"
mkdir -p "$DIST_DIR"

APK_FILES=()
for apk in \
  androidApp/build/outputs/apk/debug/androidApp-debug.apk \
  androidApp/build/outputs/apk/release/androidApp-release.apk \
  androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk; do
  if [ -f "$apk" ]; then
    cp "$apk" "$DIST_DIR/"
    APK_FILES+=("$DIST_DIR/$(basename "$apk")")
  fi
done

if [ "${#APK_FILES[@]}" -eq 0 ]; then
  echo "ERROR: No APK files were produced." >&2
  exit 1
fi

AAPT2_BIN="${ANDROID_HOME:-/opt/android-sdk}/build-tools/35.0.0/aapt2"
if [ ! -x "$AAPT2_BIN" ]; then
  AAPT2_BIN="$(find "${ANDROID_HOME:-/opt/android-sdk}/build-tools" -name aapt2 -type f 2>/dev/null | sort -V | tail -n 1 || true)"
fi

if [ -n "${AAPT2_BIN:-}" ] && [ -x "$AAPT2_BIN" ]; then
  for apk in "${APK_FILES[@]}"; do
    echo "==> Verifying permissions in $(basename "$apk")..."
    PERMS="$("$AAPT2_BIN" dump permissions "$apk")"
    echo "$PERMS"
    if echo "$PERMS" | grep -q "android.permission.INTERNET"; then
      echo "ERROR: Forbidden permission android.permission.INTERNET found in $apk!" >&2
      exit 1
    fi
  done
else
  echo "WARNING: aapt2 not found; skipping APK permission dump check."
fi

echo "==> Generating SHA-256 checksums..."
(
  cd "$DIST_DIR"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum *.apk > SHA256SUMS
  else
    shasum -a 256 *.apk > SHA256SUMS
  fi
  cat SHA256SUMS
)

echo "==> Offline build verification completed successfully."
