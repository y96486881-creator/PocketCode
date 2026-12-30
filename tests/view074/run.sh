#!/usr/bin/env bash
# Copy this folder to scratch, stage the dependency jars here, then supply an absolute project path.
set -euo pipefail
cd "$(dirname "$0")"
src=$(cd "$1" && pwd); dst=$(mktemp -d);trap 'rm -rf -- "$dst"' EXIT
J=app/src/main/java/dev/spike/codex
cp="$dst:$src/libs/*:$ANDROID_JAR:spi"
for f in *.jar;do [[ $f == android-all-* || $f == nativeruntime-dist-* || $f == kotlin-* ]]||cp="$cp:$f";done
javac --release 11 -d "$dst" -cp "$cp" Only28.java
mode=${2:-ViewBench}
[[ $mode == ViewBench || $mode == PreviewTest || $mode == AnchorTest || $mode == ThemeTest ]]
bash "$src/tools/resources.sh" "$dst"
mkdir -p "$dst/com/android/tools"
cat >"$dst/com/android/tools/test_config.properties" <<PROPERTIES
android_merged_manifest=$src/app/src/main/AndroidManifest.xml
android_merged_resources=$src/app/src/main/res
android_merged_assets=$src/app/src/main/assets
android_resource_apk=${RESOURCE_APK:-$dst/resources.apk}
android_custom_package=dev.spike.codex
PROPERTIES
javac --release 11 -cp "$cp" -d "$dst" "$dst/gen/dev/spike/codex/R.java" "$src/$J/"*.java "$mode.java"
java -cp "$cp" -Drobolectric.offline=true -Drobolectric.dependency.dir=. -Drobolectric.logging.enabled=true org.junit.runner.JUnitCore "dev.spike.codex.$mode"
