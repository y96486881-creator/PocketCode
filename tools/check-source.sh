#!/usr/bin/env bash
# Source-only checks. No APK, native runtime, credentials or connected device.
set -euo pipefail
cd "$(dirname "$0")/.."
export BUILD_TOOLS=${BUILD_TOOLS:-${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0}
export ANDROID_JAR=${ANDROID_JAR:-${ANDROID_HOME:?Set ANDROID_HOME}/platforms/android-36/android.jar}
export PYTHONDONTWRITEBYTECODE=1
version=$(python3 tools/project_version.py)
echo "Checking PocketCode $version"
python3 tools/dependencies.py
python3 tools/check-toml.py
python3 tools/audit-160.py >/dev/null
python3 tools/audit-162.py >/dev/null
echo "UI structure checks passed"

tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
bash tools/resources.sh "$tmp"
jvm=(-Xmixed -XX:+TieredCompilation -XX:TieredStopAtLevel=1)
# These tests exercise the JVM branch of the safety suite. ARM64 runs separately.
javac "${jvm[@]/#/-J}" --release 11 -encoding UTF-8 -cp "libs/*:$ANDROID_JAR" \
  -d "$tmp/classes" "$tmp/gen/dev/spike/codex/R.java" app/src/main/java/dev/spike/codex/*.java \
  tests/{PhoneSmoke,ProbeSmoke,Smoke*,Paper165,NativeSession162,Native130,Native121,Native120,Cache080,Native100,Native110,OfflineToolCall101,SdkOnline110,Bench074}.java \
  tools/ThemeReport.java
check_report() {
  python3 - "$1" "$tmp/$1.json" <<'PY'
import json, sys
from pathlib import Path

name, path = sys.argv[1:]
minimum = {"Smoke164": 57, "Paper165": 15, "Smoke166": 37, "Smoke172": 54,
           "SmokeSafety172": 75, "SmokeReplies173": 30, "widgets": 164}
report = json.loads(Path(path).read_text())
if report["providerTraffic"] is not False:
    raise SystemExit(f"{name} reported provider traffic")
if not report["checks"] == len(report["names"]) == len(set(report["names"])) >= minimum[name]:
    raise SystemExit(f"Incomplete or duplicate checks in {name}")
print(name, report["checks"])
PY
}
for test in Smoke164 Paper165 Smoke166 Smoke172 SmokeSafety172 SmokeReplies173; do
  java "${jvm[@]}" -Xmx768m -ea -cp "$tmp/classes:libs/*:$ANDROID_JAR" "dev.spike.codex.$test" >"$tmp/$test.json"
  check_report "$test"
done
java "${jvm[@]}" -cp "$tmp/classes" ThemeReport themes/*.json
python3 tools/run-framework-160.py >"$tmp/widgets.json"
check_report widgets
