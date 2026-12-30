#!/usr/bin/env bash
set -euo pipefail
src=$(cd "$(dirname "$0")/../.." && pwd)
out=$(mktemp -d)
trap 'rm -rf -- "$out"' EXIT
cd "$out"
bash "$src/tools/resources.sh" "$out"
mkdir classes dex
"$BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest "$src/tests/install/AndroidManifest.xml" -o q.apk
javac --release 11 -encoding UTF-8 -cp "$ANDROID_JAR:$src/libs/*" -d classes gen/dev/spike/codex/R.java "$src/app/src/main/java/dev/spike/codex/"*.java "$src/tests/install/DeviceProbe.java"
jar cf all.jar -C classes .
printf '%s\n' '-keep class dev.spike.codex.DeviceProbe { *; }' '-keep class dev.spike.codex.ApkInstallProvider { *; }' '-dontwarn **' > qa.pro
java -cp "$D8_JAR" com.android.tools.r8.R8 --min-api 26 --lib "$ANDROID_JAR" --pg-conf qa.pro --output dex all.jar
jar uf q.apk -C dex classes.dex
"$BUILD_TOOLS/zipalign" -f 4 q.apk aligned.apk
keytool -genkeypair -noprompt -keystore "$out/qa.p12" -storetype PKCS12 -storepass:env PROBE_PASS -alias localtest -keyalg RSA -validity 7 -dname 'CN=Local QA'
"$BUILD_TOOLS/apksigner" sign --ks qa.p12 --ks-pass env:PROBE_PASS --v4-signing-enabled false --out "${OUT_APK:?}" aligned.apk
