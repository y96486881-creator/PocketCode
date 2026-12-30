#!/usr/bin/env bash
set -euo pipefail
# Android SDK only. Set RUNTIME to the output of runtime-from-apk.py.
project=$(cd "$(dirname "$0")/.." && pwd)
version=$(python3 -B "$project/tools/project_version.py")
python3 "$project/tools/check-toml.py"
bt=${BUILD_TOOLS:-${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0}
platform=${ANDROID_JAR:-${ANDROID_HOME:?Set ANDROID_HOME}/platforms/android-36/android.jar}
libs="$project/libs"
python3 -B "$project/tools/dependencies.py"
runtime=${RUNTIME:-$project/work/runtime}
so=${SO_DIR:-$runtime/arm64-v8a}
if [[ ! -f "$runtime/pytest.zip" ]]; then
  echo 'Missing runtime. See docs/BUILD.md for the separate full build.' >&2
  exit 2
fi
mkdir -p "${WORK:-$project/work}"
work=$(mktemp -d "${WORK:-$project/work}/build.XXXXXXXX")
mkdir -p "$work"/{assets,gen,classes,dex}
cp "$project/app/src/main/assets/runtime.json" "$work/assets/"
if [[ -n "${ASSETS_DIR:-}" ]];then cp "$ASSETS_DIR/cert.pem" "$work/assets/";else cp "$runtime/cacerts.pem" "$work/assets/cert.pem";fi
cp "$runtime/pytest.zip" "$work/assets/"
python3 - "$work/assets/pytest.zip" <<'PYTEST'
from pathlib import Path
import hashlib, sys
if hashlib.sha256(Path(sys.argv[1]).read_bytes()).hexdigest() != 'fa21c848ed85f30c58a3670a5509a9cdfaea310985dee114c194b888f71993b0':
    raise SystemExit('Unexpected pytest archive')
PYTEST
javac -J-Xmixed -J-XX:+TieredCompilation -J-XX:TieredStopAtLevel=1 --release 11 -encoding UTF-8 -d "$work/assets" "$project/tools/PocketParse.java"
cp "$runtime/scripts.zip" "$work/assets/"
python3 "$project/tools/verify-runtime.py" "$so" "$work/assets"
"$bt/aapt2" compile --dir "$project/app/src/main/res" -o "$work/res.zip"
"$bt/aapt2" link -I "$platform" --manifest "$project/app/src/main/AndroidManifest.xml" \
  -A "$work/assets" --java "$work/gen" \
  --min-sdk-version 26 --target-sdk-version 36 -o "$work/resources.apk" "$work/res.zip"
# org.json is supplied by the Android platform. The standalone jar is JVM-test only.
jars=("$libs/annotations-13.0.jar" "$libs/okhttp-4.12.0.jar" "$libs/okio-jvm-3.6.0.jar" "$libs"/kotlin-stdlib*.jar)
# Only the temporary dex input is modified. Disable the dependency's Android log sink.

mkdir -p "$work/log-adapter"
javac -J-Xmixed -J-XX:+TieredCompilation -J-XX:TieredStopAtLevel=1 --release 11 -encoding UTF-8 -d "$work/log-adapter" "$project/tools/no-log/AndroidLog.java"
cp "$libs/okhttp-4.12.0.jar" "$work/okhttp.jar"
jar --update --file "$work/okhttp.jar" -C "$work/log-adapter" okhttp3/internal/platform/android/AndroidLog.class
jars[1]="$work/okhttp.jar"
cp_path="$platform";for file in "${jars[@]}";do cp_path="$cp_path:$file";done
javac -J-Xmixed -J-XX:+TieredCompilation -J-XX:TieredStopAtLevel=1 --release 11 -encoding UTF-8 -cp "$cp_path" -d "$work/classes" \
  "$work/gen/dev/spike/codex/R.java" "$project/app/src/main/java/dev/spike/codex/"*.java
jar --create --file "$work/classes.jar" -C "$work/classes" .
case "${DEXER:-r8}" in
  d8) java -Xmixed -XX:+TieredCompilation -XX:TieredStopAtLevel=1 -Xmx768m -cp "${D8_JAR:-$bt/lib/d8.jar}" com.android.tools.r8.D8 --min-api 26 --release --lib "$platform" --output "$work/dex" "$work/classes.jar" "${jars[@]}" ;;
  r8) java -Xmixed -XX:+TieredCompilation -XX:TieredStopAtLevel=1 -Xmx768m -cp "${D8_JAR:-$bt/lib/d8.jar}" com.android.tools.r8.R8 --min-api 26 --release --lib "$platform" \
        --pg-conf "$project/tools/proguard-080.pro" --pg-map-output "$work/mapping.txt" \
        --output "$work/dex" "$work/classes.jar" "${jars[@]}" ;;
  *) echo "DEXER must be d8 or r8" >&2;exit 2;;
esac
wc -c "$work/dex/"*.dex
python3 - "$work" "$so" <<'PY'
from pathlib import Path
import sys,zipfile
work,so=map(Path,sys.argv[1:]);dex=sorted((work/'dex').glob('*.dex'))
if not dex:raise SystemExit('No dex generated')
with zipfile.ZipFile(work/'resources.apk') as src,zipfile.ZipFile(work/'merged.apk','w') as dst:
    for i in src.infolist():dst.writestr(i,src.read(i))
    for f in dex:dst.write(f,f.name,compress_type=zipfile.ZIP_DEFLATED)
    for f in sorted(so.glob('*.so')):dst.write(f,'lib/arm64-v8a/'+f.name,compress_type=zipfile.ZIP_DEFLATED,compresslevel=6)
PY
"$bt/zipalign" -f -P 16 4 "$work/merged.apk" "$work/aligned.apk"
"$bt/zipalign" -c -P 16 4 "$work/aligned.apk"
if [[ -z "${KEYSTORE:-}" ]];then
  out=${OUT_APK:-$project/PocketCode-$version-arm64-unsigned.apk}
  cp "$work/aligned.apk" "$out"
  echo "Built unsigned APK (not installable until signed): $out"
else
  out=${OUT_APK:-$project/PocketCode-$version-arm64.apk}
  signer=("$bt/apksigner")
if [[ -n "${APKSIGNER_JAR:-}" ]]; then signer=(java -jar "$APKSIGNER_JAR"); fi
  options=();if [[ -n "${KEY_PASS:-}" ]];then export KEY_PASS;options+=(--ks-pass env:KEY_PASS --key-pass env:KEY_PASS);fi
  if [[ -n "${KEY_PASS_FILE:-}" ]]; then options=(--ks-pass "file:$KEY_PASS_FILE"); fi
  "${signer[@]}" sign --ks "$KEYSTORE" --ks-key-alias "${KEY_ALIAS:-pocketcode}" "${options[@]}" \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
    --out "$work/signed.apk" "$work/aligned.apk"
  "${signer[@]}" verify --verbose --print-certs "$work/signed.apk" >"$work/signer.txt"
  [[ "$(sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' "$work/signer.txt")" == 03f529b57645116162220b0fba0737ffb796309826ceecd4d745e5456e02cdd2 ]] || { echo 'PocketCode 1.5.0+ signing certificate mismatch' >&2; exit 1; }
  BUILD_TOOLS="$bt" python3 "$project/tools/verify-apk.py" "$work/signed.apk" >"$work/verified.json"
  "$bt/zipalign" -c -P 16 4 "$work/signed.apk";cp "$work/signed.apk" "$out"
  echo "Built and verified signed APK: $out"
fi
python3 -c 'import hashlib, sys; print(hashlib.file_digest(open(sys.argv[1], "rb"),"sha256").hexdigest())' "$out"
