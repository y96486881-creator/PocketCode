#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
out=${1:-"$root/runtime-inspect/libmanager.so"}
mkdir -p "$(dirname "$out")"
tmp=$(mktemp -d); trap 'rm -rf -- "$tmp"' EXIT
python3 -c 'import json,sys;print(json.dumps(open(sys.argv[1]).read()))' "$root/native/micro.py" >"$tmp/micro.inc"
"${CC:-clang}" -I"$tmp" --target=aarch64-linux-android26 -fuse-ld=lld -std=c11 -Os -Wall -Wextra -Werror \
  -ffreestanding -fno-builtin -fno-stack-protector -fPIE -nostdlib -pie -Wl,--no-dynamic-linker \
  -Wl,-e,_start,-z,now,-z,relro,-z,noexecstack,--build-id=sha1 -Wl,-z,max-page-size=16384 \
  "$root/native/manager.c" -o "$out"
reader=${READELF:-readelf}
"$reader" -lW "$out" | tee "$out.headers"
awk '/^  LOAD / {count++;if($NF!="0x4000") bad=1} END{exit !count||bad}' "$out.headers"
rm "$out.headers"
if "$reader" -rdW "$out" | grep -E 'NEEDED|R_AARCH64_'; then echo 'unexpected dependencies/relocations' >&2; exit 1; fi
sha256sum "$out"
