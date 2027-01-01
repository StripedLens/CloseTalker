#!/usr/bin/env bash
set -euo pipefail

# Verifies deterministic offline Android build, inspects APK permissions via aapt2
# (allowing android.permission.INTERNET strictly for optional GitHub Releases updates while
# rejecting cloud push / ad-tracking permissions), verifies APK signatures with apksigner,
# and generates SHA-256 checksums for staged APKs.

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

is_truthy() {
  local val
  val="$(printf '%s' "${1:-}" | tr '[:upper:]' '[:lower:]')"
  [ "$val" = "true" ]
}

ALLOW_UNSIGNED_RELEASE=false
if is_truthy "${CLOSETALKER_ALLOW_UNSIGNED_RELEASE:-}"; then
  ALLOW_UNSIGNED_RELEASE=true
fi

GRADLE_ARGS=()
for arg in "$@"; do
  case "$arg" in
    --allow-unsigned-release)
      ALLOW_UNSIGNED_RELEASE=true
      GRADLE_ARGS+=("-PallowUnsignedRelease=true")
      ;;
    -PallowUnsignedRelease=*)
      if is_truthy "${arg#-PallowUnsignedRelease=}"; then
        ALLOW_UNSIGNED_RELEASE=true
      fi
      GRADLE_ARGS+=("$arg")
      ;;
    *)
      GRADLE_ARGS+=("$arg")
      ;;
  esac
done

resolve_sdk_tool() {
  local tool_name="$1"
  local candidate=""
  local sdk_roots=()

  if [ -n "${ANDROID_HOME:-}" ]; then
    sdk_roots+=("$ANDROID_HOME")
  fi
  if [ -n "${ANDROID_SDK_ROOT:-}" ] && [ "${ANDROID_SDK_ROOT}" != "${ANDROID_HOME:-}" ]; then
    sdk_roots+=("$ANDROID_SDK_ROOT")
  fi
  if [ "${#sdk_roots[@]}" -eq 0 ]; then
    sdk_roots+=("/opt/android-sdk")
  fi

  local sdk_root
  for sdk_root in "${sdk_roots[@]}"; do
    if [ -x "$sdk_root/build-tools/35.0.0/$tool_name" ]; then
      candidate="$sdk_root/build-tools/35.0.0/$tool_name"
      break
    fi
    if [ -d "$sdk_root/build-tools" ]; then
      candidate="$(find "$sdk_root/build-tools" -name "$tool_name" -type f 2>/dev/null | sort -V | tail -n 1 || true)"
      if [ -n "$candidate" ] && [ -x "$candidate" ]; then
        break
      fi
      candidate=""
    fi
  done

  if [ -z "$candidate" ] || [ ! -x "$candidate" ]; then
    candidate="$(command -v "$tool_name" 2>/dev/null || true)"
  fi

  if [ -z "$candidate" ] || [ ! -x "$candidate" ]; then
    return 1
  fi

  printf '%s\n' "$candidate"
}

echo "==> Running offline Gradle tests and universal APK builds..."
./gradlew --offline "${GRADLE_ARGS[@]}" \
  :shared:testDebugUnitTest \
  :androidApp:testDebugUnitTest \
  :androidApp:assembleDebug \
  :androidApp:assembleRelease

DIST_DIR="$ROOT_DIR/dist"
mkdir -p "$DIST_DIR"
rm -f "$DIST_DIR"/*.apk "$DIST_DIR/SHA256SUMS"

APK_FILES=()
APK_BASENAMES=()
for apk in \
  androidApp/build/outputs/apk/debug/androidApp-debug.apk \
  androidApp/build/outputs/apk/release/androidApp-release.apk \
  androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk; do
  if [ -f "$apk" ]; then
    apk_name="$(basename "$apk")"
    if [ "$apk_name" = "androidApp-release-unsigned.apk" ] && [ "$ALLOW_UNSIGNED_RELEASE" != "true" ]; then
      echo "ERROR: Unsigned release APK ($apk_name) is not allowed by default." >&2
      echo "Configure release signing credentials or explicitly opt in with -PallowUnsignedRelease=true or CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true." >&2
      exit 1
    fi
    cp "$apk" "$DIST_DIR/"
    APK_FILES+=("$DIST_DIR/$apk_name")
    APK_BASENAMES+=("$apk_name")
  fi
done

if [ "${#APK_FILES[@]}" -eq 0 ]; then
  echo "ERROR: No APK files were produced." >&2
  exit 1
fi

if ! AAPT2_BIN="$(resolve_sdk_tool aapt2)"; then
  echo "ERROR: aapt2 not found in ANDROID_HOME, ANDROID_SDK_ROOT, or PATH. Cannot verify APK permissions." >&2
  exit 1
fi

if ! APKSIGNER_BIN="$(resolve_sdk_tool apksigner)"; then
  echo "ERROR: apksigner not found in ANDROID_HOME, ANDROID_SDK_ROOT, or PATH. Cannot verify APK signatures." >&2
  exit 1
fi

for apk in "${APK_FILES[@]}"; do
  apk_name="$(basename "$apk")"
  echo "==> Verifying permissions in $apk_name..."
  PERMS="$("$AAPT2_BIN" dump permissions "$apk")"
  echo "$PERMS"
  for forbidden in \
    "com.google.android.c2dm.permission.RECEIVE" \
    "com.google.android.gms.permission.AD_ID"; do
    if echo "$PERMS" | grep -q "$forbidden"; then
      echo "ERROR: Forbidden cloud/tracking permission $forbidden found in $apk!" >&2
      exit 1
    fi
  done

  if [ "$apk_name" = "androidApp-release-unsigned.apk" ]; then
    echo "WARNING: Skipping apksigner verify for $apk_name because unsigned release opt-in is enabled."
    continue
  fi

  echo "==> Verifying signature in $apk_name..."
  "$APKSIGNER_BIN" verify "$apk"
done

echo "==> Generating SHA-256 checksums..."
(
  cd "$DIST_DIR"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "${APK_BASENAMES[@]}" > SHA256SUMS
  else
    shasum -a 256 "${APK_BASENAMES[@]}" > SHA256SUMS
  fi
  cat SHA256SUMS
)

echo "==> Offline build verification completed successfully."
