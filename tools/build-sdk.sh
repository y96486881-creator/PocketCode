#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$1
mkdir -p "$out"
common=(--target=aarch64-linux-android26 -fuse-ld=lld -Os -nostdlib -Wl,-z,max-page-size=16384,-z,now,-z,relro,-z,noexecstack,--build-id=sha1)
inc=(--sysroot="$SYSROOT" -I"$SYSROOT/include" -I"$SYSROOT/include/aarch64-linux-android")
clang "${common[@]}" -ffreestanding -fno-stack-protector -fno-builtin -fPIE -pie -Wl,--no-dynamic-linker,-e,_start native/sdk.c -o "$out/libsdklaunch.so"
clang "${common[@]}" "${inc[@]}" -shared -fPIC -D_GNU_SOURCE -Wl,-soname,libjhome.so native/jhome.c "$BIONIC/libc.so" "$BIONIC/libdl.so" -o "$out/libjhome.so"
clang++ "${common[@]}" "${inc[@]}" -shared -fPIC -fno-exceptions -fno-rtti -nostdinc++ -Wl,-soname,libandroid-spawn.so,-s native/spawn/posix_spawn.cpp "$BIONIC/libc.so" -o "$out/libpcspawn.so"
clang "${common[@]}" "${inc[@]}" -shared -fPIC -Wl,-soname,libnodestack.so native/nodestack.c "$BIONIC/libc.so" "$BIONIC/libdl.so" -o "$out/libnodestack.so"
