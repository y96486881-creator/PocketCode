#!/usr/bin/env bash
# Generate the same final IDs for desktop tests and the Android build.
set -euo pipefail
project=$(cd "$(dirname "$0")/.." && pwd)
work=$1
mkdir -p "$work/gen"
"$BUILD_TOOLS/aapt2" compile --dir "$project/app/src/main/res" -o "$work/res.zip"
"$BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest "$project/app/src/main/AndroidManifest.xml" \
  --java "$work/gen" --min-sdk-version 26 --target-sdk-version 36 \
  -o "$work/resources.apk" "$work/res.zip"
