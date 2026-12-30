#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
cd "${1:-$root}"; out=${2:-$root/work/smoke110}; stage=$(mktemp -d);trap 'rm -rf -- "$stage"' EXIT
mkdir -p "$out" "$stage/data"; out=$(cd "$out" && pwd); cp="$stage/classes:libs/*:$ANDROID_JAR${HTTP_SERVER_JAR:+:$HTTP_SERVER_JAR}"
python3 tools/check-toml.py
bash tools/resources.sh "$stage"
# Some Android JDK launchers default to interpreter-only mode. Match check-source.sh.
jvm=(-Xmixed -XX:+TieredCompilation -XX:TieredStopAtLevel=1)
javac "${jvm[@]/#/-J}" --release 11 -encoding UTF-8 -cp "$cp" -d "$stage/classes" "$stage/gen/dev/spike/codex/R.java" app/src/main/java/dev/spike/codex/*.java tests/{PhoneSmoke,ProbeSmoke,Smoke07*,Smoke080,Smoke090,Smoke100,Smoke101,Smoke110,Smoke120,Smoke121,Smoke130,Smoke140,Smoke150,Smoke160,Smoke161,SmokeInspection,SmokeCleanup,SmokeHygiene,SmokeConcurrency,SmokeHandoff,SmokeQuestion,SmokeUx163,Smoke164,Smoke166,SmokeHarness170,Smoke172,SmokeSafety172,SmokeReplies173,Paper165,NativeSession162,Native130,Native121,Native120,Cache080,Native100,Native110,OfflineToolCall101,SdkOnline110}.java "$root/tests/Bench074.java"
if [[ ${3:-} = r8 ]];then
 javac "${jvm[@]/#/-J}" --release 11 -d "$stage/adapter" tools/no-log/AndroidLog.java
 cp libs/okhttp-4.12.0.jar "$stage/okhttp.jar"
 jar uf "$stage/okhttp.jar" -C "$stage/adapter" okhttp3/internal/platform/android/AndroidLog.class
 jar cf "$stage/tests.jar" -C "$stage/classes" .
 echo '-keep class dev.spike.codex.*Smoke* { public static void main(java.lang.String[]); }' > "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Paper165 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Cache080 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.OfflineToolCall101 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.NativeSession162 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Native130 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Native121 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Native120 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Native110 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 echo '-keep class dev.spike.codex.Native100 { public static void main(java.lang.String[]); }' >> "$stage/jvm.pro"
 extra_lib=()
 if [[ -n "${HTTP_SERVER_JAR:-}" ]]; then extra_lib+=(--lib "$HTTP_SERVER_JAR"); fi
 java -cp "${D8_JAR:-$BUILD_TOOLS/lib/d8.jar}" com.android.tools.r8.R8 --classfile --release "${extra_lib[@]}" --lib "$JAVA_HOME" --lib "$ANDROID_JAR" --lib libs/json-20250517.jar --pg-conf "$root/tools/proguard-080.pro" --pg-conf "$stage/jvm.pro" --output "$stage/shrunk.jar" "$stage/tests.jar" "$stage/okhttp.jar" libs/{annotations*,kotlin*,okio*}.jar
 # Optionally retain this exact optimized test suite in the private build directory.
 if [[ -n "${PC_TEST_ARTIFACT:-}" ]]; then cp "$stage/shrunk.jar" "$PC_TEST_ARTIFACT"; fi
 cp="$stage/shrunk.jar:libs/json-20250517.jar:$ANDROID_JAR${HTTP_SERVER_JAR:+:$HTTP_SERVER_JAR}"
fi
run(){ java "${jvm[@]}" -Duser.language=en -ea -cp "$cp" dev.spike.codex."$@"; }
run PhoneSmoke "$stage/data" >"$out/PhoneSmoke.json"
run Smoke07 >"$out/Smoke07.json"
run Smoke073 >"$out/Smoke073.txt"
if [[ -e tests/Smoke074.java ]];then run Smoke074 >"$out/Smoke074.json";fi
run Smoke080 "$stage/data" "$root/app/src/main/res/values/strings.xml" >"$out/Smoke080.json"
run Smoke090 "$stage/data" "$root/app/src/main/assets/runtime.json" >"$out/Smoke090.json"
run Smoke100 >"$out/Smoke100.json"
run Smoke101 >"$out/Smoke101.json"
run Smoke110 >"$out/Smoke110.json"
run Smoke121 >"$out/Smoke121.json"
run Smoke130 >"$out/Smoke130.json"
run Smoke140 "${CACHE_RUNTIME:-}" >"$out/Smoke140.json"
if [[ -n "${CACHE_RUNTIME:-}" ]]; then
    : "$PC_SDK_ZIP" "$PC_DEMO"
    run OfflineToolCall101 "$CACHE_RUNTIME" "${CACHE_PUBLIC:-$stage/data}" >"$out/OfflineToolCall101.json"
    run Native100 "$CACHE_RUNTIME" "${CACHE_GIT_PUBLIC:-${CACHE_PUBLIC:-$stage/data}}" >"$out/Native100.json"
    run Cache080 "$CACHE_RUNTIME" "${CACHE_GIT_PUBLIC:-${CACHE_PUBLIC:-$stage/data}}" >"$out/Cache080.json"
    java "${jvm[@]}" -Dmap100=true -ea -cp "$cp" dev.spike.codex.Cache080 "$CACHE_RUNTIME" "${CACHE_GIT_PUBLIC:-${CACHE_PUBLIC:-$stage/data}}" >"$out/Cache080-map.json"
    run NativeSession162 "$CACHE_RUNTIME" "${CACHE_GIT_PUBLIC:-${CACHE_PUBLIC:-$stage/data}}" >"$out/NativeSession162.json"
    run Native130 "$CACHE_RUNTIME" >"$out/Native130.json"
    run Native121 "$CACHE_RUNTIME" "${CACHE_GIT_PUBLIC:-${CACHE_PUBLIC:-$stage/data}}" >"$out/Native121.json"
    run Native120 "$CACHE_RUNTIME" "${CACHE_PUBLIC:-$stage/data}" "$PC_SDK_ZIP" >"$out/Native120.json"
    run Native110 "$CACHE_RUNTIME" "${CACHE_PUBLIC:-$stage/data}" "$PC_SDK_ZIP" "$PC_DEMO" >"$out/Native110.json"
fi
export PROBE_STORE_PASS="$(python3 -c 'import secrets;print(secrets.token_hex(24))')"
keytool -genkeypair -noprompt -keystore "$stage/fixture.p12" -storetype PKCS12 -storepass:env PROBE_STORE_PASS -keypass:env PROBE_STORE_PASS -alias local-probe -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=PocketCode Loopback Fixture,O=Test Only' -ext SAN=ip:127.0.0.1
run Smoke120 "$stage/fixture.p12" >"$out/Smoke120.json"
run ProbeSmoke "$stage/fixture.p12" "$out/ProbeSmoke.json"
if [[ ${3:-} != r8 ]];then run Bench074 "$out" >"$out/bench.csv";fi
run Smoke150 "${PC_APK:-}" >"$out/Smoke150.json"
run Smoke160 >"$out/Smoke160.json"
run Smoke161 >"$out/Smoke161.json"
run SmokeCleanup >"$out/SmokeCleanup.json"
run SmokeHygiene >"$out/SmokeHygiene.json"
run SmokeInspection >"$out/SmokeInspection.json"
for name in SmokeConcurrency SmokeHandoff SmokeQuestion SmokeUx163 Smoke164; do
    run "$name" >"$out/$name.json"
done
python3 - "$out" <<'CHECK'
from pathlib import Path
import sys,json,re
out=Path(sys.argv[1])
expected={'PhoneSmoke':226,'ProbeSmoke':48,'Smoke07':92,'Smoke074':58,'Smoke080':103,'Smoke090':60,'Smoke100':96,'Smoke101':10,'Smoke110':52,'Smoke120':80}
total=0
for name,count in expected.items():
    d=json.loads((out/(name+'.json')).read_bytes())
    n=d.get('checksPassed',d['checks'])
    names=d.get('names',d['checks'])
    if n!=count or not isinstance(names,list) or len(names)!=n:
        raise SystemExit('Incorrect check count for '+name)
    if name!='Smoke120':
        baseline=json.loads(Path('tests/baseline-110.json').read_bytes())[name]
        # One benchmark embeds wall time in its name. The original <50ms assertion still runs.
        def stable(label):return re.sub(r' [(]actual=[0-9]+ms[)]$', '', label.replace("35 actual core","36 actual core").replace("9 optional tools","8 optional tools"))
        if not set(map(stable,baseline)).issubset(set(map(stable,names))):raise SystemExit('missing original checks: '+name)
    elif d['localRequests'] or d['providerTraffic'] or d['outputLimit']!=16 or d['fixtureRequests']!=13:
        raise SystemExit('bad group diagnostic budget')
    print(name,n)
    total+=n
if (out/'Smoke073.txt').read_text().strip()!='Smoke073: 16/16 passed' or total+16!=841:
    raise SystemExit('Incomplete regression suite')
print('PASS',total+16,'/',total+16,'(759 baseline + 2 reasoning labels + 80 settings checks)')
upgrade=json.loads((out/'Smoke121.json').read_bytes())
if upgrade['checks']!=74 or len(set(upgrade['names']))!=74 or upgrade['providerTraffic']:raise SystemExit('Incomplete Smoke121')
print('Smoke121',upgrade['checks'],'checks passed')
new=json.loads((out/'Smoke130.json').read_bytes())
if new['checks']!=126 or len(set(new['names']))!=126 or new['providerTraffic']:raise SystemExit('Incomplete Smoke130')
print('Smoke130',new['checks'],'checks passed')
deep=json.loads((out/'Smoke140.json').read_bytes())
if deep['checks']!=(82 if deep['arm64'] else 68) or len(set(deep['names']))!=deep['checks'] or deep['providerTraffic']:raise SystemExit('Incomplete Smoke140')
if deep['arm64'] and (deep['metrics']['nativeDenied']!=1 or deep['metrics']['pytestExit'] or deep['metrics']['venvExit']):raise SystemExit('Incomplete real native checks')
print('Smoke140',deep['checks'],'checks passed')
print('JVM complete',total+16+74+new['checks']+deep['checks'])
if (out/'OfflineToolCall101.json').exists():
    native=json.loads((out/'OfflineToolCall101.json').read_bytes())
    if native['checks'] != 20 or len(native['names']) != 20 or not native['appServerToolReturned'] or native['execCommandExit'] != 0 or not native['disabledHostRejected'] or native['providerTraffic']:
        raise SystemExit('Incomplete offline tool bridge regression')
    print('OfflineToolCall101',native['checks'],'checks passed')
    old_native=json.loads((out/'Native100.json').read_bytes())
    if old_native['checks'] != 34 or len(old_native['names']) != 34:
        raise SystemExit('Incomplete original native regression')
    print('Native100',old_native['checks'],'checks passed')
    for group,n in [('Cache080',14),('Cache080-map',17),('Native110',34),('Native120',68),('Native121',27),('Native130',11)]:
        data=json.loads((out/(group+'.json')).read_bytes())
        if data['checks']!=n or len(data['names'])!=n or data['providerTraffic']:raise SystemExit('Incomplete '+group)
        if group.startswith('Cache') and data['identicalPrefixItems']!=data['inputItems']:raise SystemExit('unstable prefix')
        print(group,n,'checks passed')
    print('Baseline',total+16+20+34+14+17+34+68+74+27+new['checks']+11+deep['checks'])
latest=json.loads((out/'Smoke150.json').read_bytes())
if latest['checks']!=(53 if latest['apk'] else 50) or len(set(latest['names']))!=latest['checks'] or latest['providerTraffic']:raise SystemExit('Incomplete Smoke150')
print('Smoke150',latest['checks'],'checks passed')
ui=json.loads((out/'Smoke160.json').read_bytes())
if ui['checks']!=52 or len(set(ui['names']))!=52 or ui['providerTraffic']:raise SystemExit('Incomplete Smoke160')
print('Smoke160',ui['checks'],'checks passed')
patch=json.loads((out/'Smoke161.json').read_bytes())
if patch['checks']!=45 or len(set(patch['names']))!=45:raise SystemExit('Incomplete Smoke161')
print('Smoke161',patch['checks'],'checks passed')
inspection=json.loads((out/'SmokeInspection.json').read_bytes())
if inspection['checks']!=52 or len(set(inspection['names']))!=52:raise SystemExit('Incomplete SmokeInspection')
print('SmokeInspection',inspection['checks'],'checks passed')
cleanup=json.loads((out/'SmokeCleanup.json').read_bytes())
if cleanup['checks']!=33 or len(set(cleanup['names']))!=33 or cleanup['providerTraffic']:raise SystemExit('Incomplete SmokeCleanup')
print('SmokeCleanup',cleanup['checks'],'checks passed')
hygiene=json.loads((out/'SmokeHygiene.json').read_bytes())
if hygiene['checks']!=24 or len(set(hygiene['names']))!=24:raise SystemExit('Incomplete SmokeHygiene')
print('SmokeHygiene',hygiene['checks'],'checks passed')
upgrade_total=0
if (out/'OfflineToolCall101.json').exists():
    lanes=json.loads((out/'NativeSession162.json').read_bytes())
    if lanes['checks']!=31 or len(set(lanes['names']))!=31 or lanes['providerTraffic'] or lanes['identicalPrefixItems']!=lanes['inputItems']:
        raise SystemExit('Incomplete NativeSession162')
    print('NativeSession162',lanes['checks'],'checks passed')
    upgrade_total+=lanes['checks']
for name,n in [('SmokeConcurrency',28),('SmokeHandoff',23),('SmokeQuestion',39),('SmokeUx163',47),('Smoke164',57)]:
    entry=json.loads((out/(name+'.json')).read_bytes())
    if entry['checks']!=n or len(set(entry['names']))!=n or entry['providerTraffic']:raise SystemExit('Incomplete '+name)
    print(name,n,'checks passed')
    upgrade_total+=n
print('Complete suite',upgrade_total+hygiene['checks']+cleanup['checks']+inspection['checks']+patch['checks']+ui['checks']+total+16+74+new['checks']+deep['checks']+latest['checks']+(225 if (out/'OfflineToolCall101.json').exists() else 0))
CHECK
cat "$out/Smoke073.txt"
run Smoke166 >"$out/Smoke166.json"
run Paper165 >"$out/Paper165.json"
run Smoke172 >"$out/Smoke172.json"
run SmokeReplies173 >"$out/SmokeReplies173.json"
run SmokeSafety172 "${CACHE_RUNTIME:-}" >"$out/SmokeSafety172.json"
if [[ -n "${CACHE_RUNTIME:-}" ]];then
    run SmokeHarness170 "$CACHE_RUNTIME" >"$out/SmokeHarness170.json"
fi
python3 - "$out" <<'CHECK170'
from pathlib import Path
import sys,json
out=Path(sys.argv[1])
safety=78 if (out/'Native100.json').exists() else 75
for group,count in [('Smoke166',37),('Paper165',15),('SmokeHarness170',62),('Smoke172',54),('SmokeReplies173',30),('SmokeSafety172',safety)]:
    if group=='SmokeHarness170' and not (out/'Native100.json').exists():continue
    data=json.loads((out/(group+'.json')).read_text())
    assert data['checks']==len(set(data['names']))==count and not data.get('providerTraffic'),group
    if group=='SmokeSafety172':
        assert {name[:3] for name in data['names']}=={'#%02d'%i for i in range(1,14)}
    print(group,count,'checks passed')
CHECK170
