#!/usr/bin/env bash
set -euo pipefail

# Unit tests for scripts/verify-offline-build.sh:
# - fails closed when aapt2 is missing
# - fails closed when apksigner is missing
# - resolves tools via ANDROID_SDK_ROOT when ANDROID_HOME is unset
# - cleans stale dist/*.apk and dist/SHA256SUMS and hashes only staged APKs
# - fails closed when apksigner verify fails
# - rejects androidApp-release-unsigned.apk unless explicit opt-in is set
# - allows androidApp-release-unsigned.apk with -PallowUnsignedRelease=true or
#   CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true while still verifying signed APKs and permissions
# - allows android.permission.INTERNET (optional GitHub Releases updates)
# - fails closed when aapt2 reports forbidden cloud push or ad-tracking permissions

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE_SCRIPT="$ROOT_DIR/scripts/verify-offline-build.sh"

TMP_ROOT="$(mktemp -d)"
trap 'rm -rf "$TMP_ROOT"' EXIT

PASS_COUNT=0

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

pass() {
  PASS_COUNT=$((PASS_COUNT + 1))
  echo "PASS: $*"
}

setup_fixture() {
  local name="$1"
  local mode="${2:-signed}"
  local fixture="$TMP_ROOT/$name"
  mkdir -p "$fixture/scripts" "$fixture/gradle/wrapper" "$fixture/sdk/build-tools/35.0.0" "$fixture/androidApp/build/outputs/apk/debug" "$fixture/androidApp/build/outputs/apk/release"
  cp "$SOURCE_SCRIPT" "$fixture/scripts/verify-offline-build.sh"
  chmod +x "$fixture/scripts/verify-offline-build.sh"

  cat > "$fixture/gradle/wrapper/gradle-wrapper.properties" <<'EOF'
distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionUrl=https\://services.gradle.org/distributions/gradle-8.8-bin.zip
distributionSha256Sum=a4b4158601f8636cdeeab09bd76afb640030bb5b144aafe261a5e8af027dc612
EOF

  cat > "$fixture/gradle/verification-metadata.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"/>
EOF

  cat > "$fixture/gradlew" <<EOF
#!/usr/bin/env bash
set -euo pipefail
mkdir -p androidApp/build/outputs/apk/debug androidApp/build/outputs/apk/release
printf 'debug-apk-bytes' > androidApp/build/outputs/apk/debug/androidApp-debug.apk
if [ "$mode" = "unsigned" ]; then
  printf 'unsigned-release-apk-bytes' > androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk
else
  printf 'signed-release-apk-bytes' > androidApp/build/outputs/apk/release/androidApp-release.apk
fi
EOF
  chmod +x "$fixture/gradlew"

  cat > "$fixture/sdk/build-tools/35.0.0/aapt2" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
echo "package: com.closetalker.android"
echo "uses-permission: name='android.permission.BLUETOOTH_SCAN'"
EOF
  chmod +x "$fixture/sdk/build-tools/35.0.0/aapt2"

  cat > "$fixture/sdk/build-tools/35.0.0/apksigner" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [ "${1:-}" != "verify" ]; then
  echo "unexpected apksigner args: $*" >&2
  exit 2
fi
echo "verified $2"
EOF
  chmod +x "$fixture/sdk/build-tools/35.0.0/apksigner"

  printf '%s\n' "$fixture"
}

# 1. Missing aapt2 fails closed
f="$(setup_fixture missing-aapt2 signed)"
rm -f "$f/sdk/build-tools/35.0.0/aapt2"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure when aapt2 is missing"
fi
grep -q "ERROR: aapt2 not found" "$f/out.log" || fail "missing aapt2 error message not found"
pass "missing aapt2 fails closed"

# 2. Missing apksigner fails closed
f="$(setup_fixture missing-apksigner signed)"
rm -f "$f/sdk/build-tools/35.0.0/apksigner"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure when apksigner is missing"
fi
grep -q "ERROR: apksigner not found" "$f/out.log" || fail "missing apksigner error message not found"
pass "missing apksigner fails closed"

# 3. Stale dist/ cleanup, ANDROID_SDK_ROOT resolution, and SHA256SUMS only hashes staged APKs
f="$(setup_fixture stale-dist-cleanup signed)"
mkdir -p "$f/dist"
printf 'stale-apk' > "$f/dist/stale-old.apk"
printf 'stale-hash  stale-old.apk\n' > "$f/dist/SHA256SUMS"
if ! env -i PATH="/usr/bin:/bin" ANDROID_SDK_ROOT="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  cat "$f/out.log" >&2
  fail "expected success with ANDROID_SDK_ROOT and signed APKs"
fi
[ ! -f "$f/dist/stale-old.apk" ] || fail "stale APK was not removed from dist/"
if grep -q "stale-old.apk" "$f/dist/SHA256SUMS"; then
  fail "stale APK appeared in dist/SHA256SUMS"
fi
grep -q "androidApp-debug.apk" "$f/dist/SHA256SUMS" || fail "androidApp-debug.apk missing from SHA256SUMS"
grep -q "androidApp-release.apk" "$f/dist/SHA256SUMS" || fail "androidApp-release.apk missing from SHA256SUMS"
(cd "$f/dist" && sha256sum -c SHA256SUMS >/dev/null) || fail "SHA256SUMS verification failed"
pass "stale dist/ cleaned, ANDROID_SDK_ROOT resolved, and SHA256SUMS matches staged APKs"

# 4. apksigner verify failure causes non-zero exit
f="$(setup_fixture apksigner-fail signed)"
cat > "$f/sdk/build-tools/35.0.0/apksigner" <<'EOF'
#!/usr/bin/env bash
echo "DOES NOT VERIFY" >&2
exit 1
EOF
chmod +x "$f/sdk/build-tools/35.0.0/apksigner"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure when apksigner verify fails"
fi
grep -q "DOES NOT VERIFY" "$f/out.log" || fail "expected apksigner failure output"
pass "apksigner verify failure fails closed"

# 5. Unsigned release APK is rejected without opt-in flag
f="$(setup_fixture unsigned-rejected unsigned)"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure for unsigned release APK without opt-in"
fi
grep -q "ERROR: Unsigned release APK (androidApp-release-unsigned.apk) is not allowed by default." "$f/out.log" || fail "expected unsigned APK rejection message"
pass "unsigned release APK rejected by default"

# 6. Unsigned release APK is accepted with -PallowUnsignedRelease=true
f="$(setup_fixture unsigned-optin-prop unsigned)"
cat > "$f/sdk/build-tools/35.0.0/apksigner" <<EOF
#!/usr/bin/env bash
set -euo pipefail
echo "\$2" >> "$f/apksigner-calls.log"
EOF
chmod +x "$f/sdk/build-tools/35.0.0/apksigner"
if ! env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" -PallowUnsignedRelease=true >"$f/out.log" 2>&1; then
  cat "$f/out.log" >&2
  fail "expected success for unsigned release APK with -PallowUnsignedRelease=true"
fi
grep -q "androidApp-debug.apk" "$f/apksigner-calls.log" || fail "expected apksigner verify to run on androidApp-debug.apk"
if grep -q "androidApp-release-unsigned.apk" "$f/apksigner-calls.log"; then
  fail "apksigner verify should not run on androidApp-release-unsigned.apk when opted in"
fi
grep -q "androidApp-release-unsigned.apk" "$f/dist/SHA256SUMS" || fail "unsigned release APK missing from SHA256SUMS"
pass "unsigned release APK accepted with -PallowUnsignedRelease=true"

# 7. Unsigned release APK is accepted with CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true
f="$(setup_fixture unsigned-optin-env unsigned)"
if ! env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  cat "$f/out.log" >&2
  fail "expected success for unsigned release APK with CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true"
fi
grep -q "androidApp-release-unsigned.apk" "$f/dist/SHA256SUMS" || fail "unsigned release APK missing from SHA256SUMS"
pass "unsigned release APK accepted with CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true"

# 8. Optional android.permission.INTERNET is allowed; forbidden cloud/tracking permissions fail closed
f="$(setup_fixture internet-perm-allowed signed)"
cat > "$f/sdk/build-tools/35.0.0/aapt2" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
echo "package: com.closetalker.android"
echo "uses-permission: name='android.permission.INTERNET'"
echo "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'"
EOF
chmod +x "$f/sdk/build-tools/35.0.0/aapt2"
if ! env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  cat "$f/out.log" >&2
  fail "expected success when android.permission.INTERNET is declared for optional updates"
fi
pass "android.permission.INTERNET allowed for optional GitHub Releases updates"

f="$(setup_fixture cloud-push-perm-fail signed)"
cat > "$f/sdk/build-tools/35.0.0/aapt2" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
echo "package: com.closetalker.android"
echo "uses-permission: name='com.google.android.c2dm.permission.RECEIVE'"
EOF
chmod +x "$f/sdk/build-tools/35.0.0/aapt2"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure when forbidden cloud push permission is present"
fi
grep -q "ERROR: Forbidden cloud/tracking permission com.google.android.c2dm.permission.RECEIVE" "$f/out.log" || fail "expected forbidden cloud permission error"
pass "forbidden cloud push permission fails closed"

# 9. Missing distributionSha256Sum fails closed before invoking Gradle
f="$(setup_fixture missing-wrapper-sha256 signed)"
grep -v '^distributionSha256Sum=' "$f/gradle/wrapper/gradle-wrapper.properties" > "$f/gradle/wrapper/gradle-wrapper.properties.tmp"
mv "$f/gradle/wrapper/gradle-wrapper.properties.tmp" "$f/gradle/wrapper/gradle-wrapper.properties"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure when distributionSha256Sum is missing"
fi
grep -q "ERROR: Missing valid distributionSha256Sum" "$f/out.log" || fail "expected missing distributionSha256Sum error"
pass "missing distributionSha256Sum fails closed"

# 10. Missing verification-metadata.xml fails closed before invoking Gradle
f="$(setup_fixture missing-verification-metadata signed)"
rm -f "$f/gradle/verification-metadata.xml"
if env -i PATH="/usr/bin:/bin" ANDROID_HOME="$f/sdk" "$f/scripts/verify-offline-build.sh" >"$f/out.log" 2>&1; then
  fail "expected failure when gradle/verification-metadata.xml is missing"
fi
grep -q "ERROR: Missing or empty Gradle dependency verification metadata" "$f/out.log" || fail "expected missing verification-metadata.xml error"
pass "missing verification-metadata.xml fails closed"

echo "OK: All $PASS_COUNT verify-offline-build.sh tests passed."
