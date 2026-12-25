#!/bin/bash
# Builds the webcam's small C program for every kind of phone, without Android's NDK: it needs nothing
# from the phone but the kernel. Usage: tools/build-cam.sh <folder for lib/>
# Needs: apt install gcc gcc-aarch64-linux-gnu gcc-arm-linux-gnueabihf linux-libc-dev-arm64-cross linux-libc-dev-armhf-cross
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); out=$1
build() { # Android's name, compiler, the kernel's headers...
  local abi=$1 cc=$2; shift 2
  local headers=(); for h in "$@"; do headers+=(-isystem "$h"); done
  mkdir -p "$out/lib/$abi"
  # Android only unpacks files that are called lib*.so. Newer phones have memory pages of 16 KB.
  "$cc" -Os -Wall -Wextra -static -nostdlib -nostdinc -fno-asynchronous-unwind-tables -fno-ident -fno-stack-protector -no-pie -fno-pie \
    -ffunction-sections -Wl,--gc-sections,--build-id=none,-z,max-page-size=16384,-z,noexecstack -s \
    -isystem "$root/cam/nolibc" "${headers[@]}" -o "$out/lib/$abi/libplugcam.so" "$root/cam/plugcam.c" -lgcc
}
build arm64-v8a aarch64-linux-gnu-gcc /usr/aarch64-linux-gnu/include
build armeabi-v7a arm-linux-gnueabihf-gcc /usr/arm-linux-gnueabihf/include
build x86_64 gcc /usr/include /usr/include/x86_64-linux-gnu
ls -l "$out"/lib/*/libplugcam.so | awk '{print $5, $9}'
