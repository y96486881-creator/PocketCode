#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d); trap 'rm -rf -- "$dest"' EXIT
bash tools/resources.sh "$dest"
cp="$dest/classes:libs/*:$ANDROID_JAR"
javac --release 11 -encoding UTF-8 -cp "$cp" -d "$dest/classes" "$dest/gen/dev/spike/codex/R.java" app/src/main/java/dev/spike/codex/*.java tests/Template100.java
java -cp "$cp" dev.spike.codex.Template100 "$dest"
cd "$dest/1"
export PATH=$BUILD_TOOLS:$PATH TMPDIR="${TMPDIR:-/tmp}"
sh build.sh
"$BUILD_TOOLS/apksigner" verify --verbose out/demo.apk
"$BUILD_TOOLS/aapt2" dump badging out/demo.apk |sed -n '1,6p'
cd ../2; node --check sw.js; python3 -c "import json;json.load(open('app.webmanifest'))"
python3 - <<'PY'
from pathlib import Path
Path('dom-test.js').write_text("const button={}, clearButton={}, value={}, navigator={}, document={querySelector:q=>q=='#add'?button:q=='#clear'?clearButton:value};\n"+Path('index.html').read_text().split('<script>')[1].split('</script>')[0]+"\nbutton.onclick();button.onclick();if(value.textContent!==2)throw Error();clearButton.onclick();if(value.textContent!==0)throw Error();console.log('PWA counter add/clear OK')")
PY
node dom-test.js
cd ../3; python3 -m unittest; node --test; test "$(python3 -m main sample.txt)" = 3; test "$(node main.js sample.txt)" = 3;echo 'Python/Node sample = 3'
