#!/bin/sh
# Build the neutral display_core KernelSU/Magisk module and embed it into the app assets.
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
ANDROID_JAR=$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -n 1)
D8=$(ls "$SDK"/build-tools/*/d8 2>/dev/null | sort -V | tail -n 1)
if [ -z "${ANDROID_JAR:-}" ] || [ ! -f "$ANDROID_JAR" ]; then
  echo "android.jar not found under $SDK/platforms" >&2
  exit 1
fi
if [ -z "${D8:-}" ] || [ ! -x "$D8" ]; then
  echo "d8 not found under $SDK/build-tools" >&2
  exit 1
fi

WORK="$ROOT/build/module-build"
rm -rf "$WORK"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/stage/payload"

find module/src -name '*.java' | sort > "$WORK/sources.txt"
javac -source 11 -target 11 -encoding UTF-8 -classpath "$ANDROID_JAR" \
  -d "$WORK/classes" @"$WORK/sources.txt"

bash "$D8" --lib "$ANDROID_JAR" --min-api 34 --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class' | sort)

cp module/module.prop "$WORK/stage/module.prop"
cp module/service.sh "$WORK/stage/service.sh"
cp module/uninstall.sh "$WORK/stage/uninstall.sh"
cp module/profile.properties "$WORK/stage/payload/profile.properties"
cp "$WORK/dex/classes.dex" "$WORK/stage/payload/daemon.dex"
chmod 0755 "$WORK/stage/service.sh" "$WORK/stage/uninstall.sh"
chmod 0644 "$WORK/stage/module.prop" "$WORK/stage/payload/profile.properties" "$WORK/stage/payload/daemon.dex"

ASSET_DIR="$ROOT/app/src/main/assets/operation_enhance"
mkdir -p "$ASSET_DIR"

python3 - "$WORK/stage" "$ASSET_DIR/module.zip" "$ASSET_DIR/manifest.json" "$ROOT/module/module.prop" <<'PY'
import hashlib
import json
import os
import sys
import zipfile

stage, zip_path, manifest_path, module_prop_path = sys.argv[1:5]

props = {}
with open(module_prop_path, encoding="utf-8") as fh:
    for line in fh:
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        props[key.strip()] = value.strip()

files = []
for base, _, names in os.walk(stage):
    for name in names:
        full = os.path.join(base, name)
        rel = os.path.relpath(full, stage).replace(os.sep, "/")
        files.append((rel, full))
files.sort()

with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
    for rel, full in files:
        info = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
        mode = 0o755 if rel in ("service.sh", "uninstall.sh") else 0o644
        info.external_attr = (0o100000 | mode) << 16
        info.compress_type = zipfile.ZIP_DEFLATED
        with open(full, "rb") as fh:
            zf.writestr(info, fh.read())

with open(zip_path, "rb") as fh:
    digest = hashlib.sha256(fh.read()).hexdigest()

manifest = {
    "moduleId": props.get("id", ""),
    "moduleName": props.get("name", ""),
    "versionName": props.get("version", ""),
    "versionCode": int(props.get("versionCode", "0") or 0),
    "protocolVersion": 1,
    "daemonClass": "display.core.DaemonMain",
    "socketRelativePath": "run/daemon.sock",
    "logRelativePath": "var/log/daemon.log",
    "zipAssetName": "module.zip",
    "zipSha256": digest,
}
with open(manifest_path, "w", encoding="utf-8") as fh:
    json.dump(manifest, fh, ensure_ascii=False, indent=2)
    fh.write("\n")

print("module zip:", zip_path)
print("sha256:", digest)
print("files:", ", ".join(rel for rel, _ in files))
PY

sh -n module/service.sh
sh -n module/uninstall.sh
echo "module build complete"
