#!/usr/bin/env bash
set -euo pipefail

# Verifies that CloseTalker's Android offline-first guardrails remain intact:
# 1. androidApp/src/main/AndroidManifest.xml may declare android.permission.INTERNET
#    strictly for optional HTTPS-only GitHub Releases update checks (core messaging and
#    first-launch flows remain 100% offline-capable).
# 2. No other AndroidManifest.xml in the repository declares android.permission.INTERNET.
# 3. androidApp/src/main/AndroidManifest.xml enforces android:usesCleartextTraffic="false",
#    android:allowBackup="false", and keeps FileProvider non-exported (android:exported="false").
# 4. No manifest declares forbidden cloud push or ad-tracking permissions.
# 5. scripts/verify-offline-build.sh continues to inspect built APK permissions via aapt2.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST_PATH="$ROOT_DIR/androidApp/src/main/AndroidManifest.xml"
VERIFY_SCRIPT="$ROOT_DIR/scripts/verify-offline-build.sh"

if [ ! -f "$MANIFEST_PATH" ]; then
  echo "ERROR: Expected manifest not found at $MANIFEST_PATH" >&2
  exit 1
fi

python3 - "$ROOT_DIR" "$MANIFEST_PATH" <<'PY'
import pathlib
import sys
import xml.etree.ElementTree as ET

root_dir = pathlib.Path(sys.argv[1])
main_manifest = pathlib.Path(sys.argv[2])

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"
INTERNET_PERM = "android.permission.INTERNET"
FORBIDDEN_PERMS = {
    "com.google.android.c2dm.permission.RECEIVE",
    "com.google.android.gms.permission.AD_ID",
}

def inspect_manifest(path: pathlib.Path, allow_internet: bool):
    tree = ET.parse(path)
    root = tree.getroot()
    for elem in root.findall("uses-permission"):
        name = elem.attrib.get(f"{ANDROID_NS}name")
        node_attr = elem.attrib.get(f"{TOOLS_NS}node")
        if name in FORBIDDEN_PERMS and node_attr != "remove":
            print(
                f"ERROR: {path.relative_to(root_dir)} declares forbidden cloud/tracking permission {name}.",
                file=sys.stderr,
            )
            sys.exit(1)
        if name == INTERNET_PERM and not allow_internet and node_attr != "remove":
            print(
                f"ERROR: {path.relative_to(root_dir)} declares {INTERNET_PERM} outside androidApp main manifest.",
                file=sys.stderr,
            )
            sys.exit(1)
    return root

main_root = inspect_manifest(main_manifest, allow_internet=True)
app_elem = main_root.find("application")
if app_elem is None:
    print(f"ERROR: {main_manifest.relative_to(root_dir)} is missing <application>.", file=sys.stderr)
    sys.exit(1)

if app_elem.attrib.get(f"{ANDROID_NS}usesCleartextTraffic") != "false":
    print(
        f'ERROR: {main_manifest.relative_to(root_dir)} must set android:usesCleartextTraffic="false".',
        file=sys.stderr,
    )
    sys.exit(1)

if app_elem.attrib.get(f"{ANDROID_NS}allowBackup") != "false":
    print(
        f'ERROR: {main_manifest.relative_to(root_dir)} must set android:allowBackup="false".',
        file=sys.stderr,
    )
    sys.exit(1)

for provider in app_elem.findall("provider"):
    if provider.attrib.get(f"{ANDROID_NS}exported") != "false":
        print(
            f'ERROR: {main_manifest.relative_to(root_dir)} provider '
            f'{provider.attrib.get(f"{ANDROID_NS}name")} must set android:exported="false".',
            file=sys.stderr,
        )
        sys.exit(1)

for manifest in sorted(root_dir.rglob("AndroidManifest.xml")):
    if "build" in manifest.parts or ".gradle" in manifest.parts:
        continue
    if manifest == main_manifest:
        continue
    inspect_manifest(manifest, allow_internet=False)

print(
    f"OK: {main_manifest.relative_to(root_dir)} satisfies offline-first guardrails "
    "(HTTPS-only optional updates, no cloud push, non-exported providers)."
)
PY

if [ ! -f "$VERIFY_SCRIPT" ] || ! grep -q "dump permissions" "$VERIFY_SCRIPT"; then
  echo "ERROR: $VERIFY_SCRIPT must verify permissions of built APKs via aapt2." >&2
  exit 1
fi

echo "OK: Offline-first permission guardrail verified."
