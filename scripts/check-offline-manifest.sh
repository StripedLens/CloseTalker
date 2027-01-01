#!/usr/bin/env bash
set -euo pipefail

# Verifies that CloseTalker's Android offline guardrail remains intact:
# 1. androidApp/src/main/AndroidManifest.xml explicitly removes android.permission.INTERNET
#    using tools:node="remove".
# 2. No AndroidManifest.xml in the repository declares android.permission.INTERNET without
#    tools:node="remove".
# 3. scripts/verify-offline-build.sh continues to enforce the APK permission check.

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

def inspect_manifest(path: pathlib.Path):
    tree = ET.parse(path)
    root = tree.getroot()
    has_remove = False
    for elem in root.findall("uses-permission"):
        name = elem.attrib.get(f"{ANDROID_NS}name")
        if name == INTERNET_PERM:
            node_attr = elem.attrib.get(f"{TOOLS_NS}node")
            if node_attr == "remove":
                has_remove = True
            else:
                print(
                    f"ERROR: {path.relative_to(root_dir)} declares {INTERNET_PERM} "
                    f"without tools:node=\"remove\" (found tools:node={node_attr!r}).",
                    file=sys.stderr,
                )
                sys.exit(1)
    return has_remove

main_has_remove = inspect_manifest(main_manifest)
if not main_has_remove:
    print(
        f"ERROR: {main_manifest.relative_to(root_dir)} must contain "
        f'<uses-permission android:name="{INTERNET_PERM}" tools:node="remove" />.',
        file=sys.stderr,
    )
    sys.exit(1)

for manifest in sorted(root_dir.rglob("AndroidManifest.xml")):
    if "build" in manifest.parts or ".gradle" in manifest.parts:
        continue
    if manifest == main_manifest:
        continue
    inspect_manifest(manifest)

print(f"OK: {main_manifest.relative_to(root_dir)} removes {INTERNET_PERM} with tools:node=\"remove\".")
PY

if [ ! -f "$VERIFY_SCRIPT" ] || ! grep -q "android.permission.INTERNET" "$VERIFY_SCRIPT"; then
  echo "ERROR: $VERIFY_SCRIPT must check that android.permission.INTERNET is absent from built APKs." >&2
  exit 1
fi

echo "OK: Offline permission guardrail verified."
