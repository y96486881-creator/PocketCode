#!/usr/bin/env bash
# Host-only Robolectric jars in a separate directory, including offline SDKs 34/35/36.
set -euo pipefail
src=$(cd "$(dirname "$0")/../.." && pwd)
cd "${ROBO_DIR:?}"
dst=$(mktemp -d); trap 'rm -rf -- "$dst"' EXIT
cp="$dst:$src/libs/*:$ANDROID_JAR"
for f in *.jar;do [[ $f == android-all-* || $f == nativeruntime-dist-* || $f == kotlin-* ]]||cp="$cp:$f";done
bash "$src/tools/resources.sh" "$dst"
mkdir -p "$dst/com/android/tools"
cat >"$dst/com/android/tools/test_config.properties" <<PROPERTIES
android_merged_manifest=$src/app/src/main/AndroidManifest.xml
android_merged_resources=$src/app/src/main/res
android_merged_assets=$src/app/src/main/assets
android_resource_apk=$dst/resources.apk
android_custom_package=dev.spike.codex
PROPERTIES
javac --release 11 -cp "$cp" -d "$dst" "$dst/gen/dev/spike/codex/R.java" "$src/app/src/main/java/dev/spike/codex/"*.java "$src/tests/install/InstallerTest.java" "$src/tests/install/WorkbenchTest.java" "$src/tests/install/ExperienceTest.java"
"${JAVA21:?}/bin/java" --add-opens=java.base/java.io=ALL-UNNAMED -cp "$cp" -Drobolectric.offline=true -Drobolectric.dependency.dir=. org.junit.runner.JUnitCore dev.spike.codex.InstallerTest dev.spike.codex.WorkbenchTest dev.spike.codex.ExperienceTest
