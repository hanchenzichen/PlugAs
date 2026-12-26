#!/bin/bash
# Builds the small C programs for the webcam, the sound card, input devices and the wireless screen, for every kind of phone and without Android's
# NDK: they need nothing from the phone but the kernel. Usage: tools/build-native.sh <folder for lib/>
# Needs: apt install gcc gcc-aarch64-linux-gnu gcc-arm-linux-gnueabihf linux-libc-dev-arm64-cross linux-libc-dev-armhf-cross
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); out=$1
build() { # Android's name, compiler, the kernel's headers...
  local abi=$1 cc=$2; shift 2
  local headers=(); for h in "$@"; do headers+=(-isystem "$h"); done
  mkdir -p "$out/lib/$abi"
  # Android only unpacks files that are called lib*.so. Newer phones have memory pages of 16 KB.
  for name in plugcam plugsnd plughid plugscreen plugshell plugwait; do "$cc" -Os -Wall -Wextra -static -nostdlib -nostdinc -fno-asynchronous-unwind-tables -fno-ident -fno-stack-protector -no-pie -fno-pie \
    -ffunction-sections -Wl,--gc-sections,--build-id=none,-z,max-page-size=16384,-z,noexecstack -s \
    -isystem "$root/native/nolibc" "${headers[@]}" -o "$out/lib/$abi/lib$name.so" "$root/native/$name.c" -lgcc; done
}
build arm64-v8a aarch64-linux-gnu-gcc /usr/aarch64-linux-gnu/include
build armeabi-v7a arm-linux-gnueabihf-gcc /usr/arm-linux-gnueabihf/include
build x86_64 gcc /usr/include /usr/include/x86_64-linux-gnu
ls -l "$out"/lib/*/lib*.so | awk '{print $5, $9}'
