#!/bin/bash
# Runs PlugAs' root helper against a real Linux kernel in a virtual machine that is phone and
# computer at once. Nothing on this computer is changed.
# Needs: apt install qemu-system-x86 dosfstools, a JDK, an empty folder /config, and tools/run-tests.sh run once.
# Usage: lab/run.sh <bzImage from lab/build-kernel.sh>
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/lab
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$cache/kotlin-stdlib-1.9.25.jar" -d "$out" "$root/core/src/main/kotlin" "$root/lab"
log=$root/build/lab.log
timeout 280 qemu-system-x86_64 -M q35 -cpu max -accel kvm -accel tcg,thread=multi -smp 2 -m 3G -nographic -no-reboot -kernel "$1" \
  -virtfs local,path=/,mount_tag=root,security_model=none,readonly=on,multidevs=remap \
  -append "console=ttyS0 quiet loglevel=4 root=root rootfstype=9p rootflags=trans=virtio,version=9p2000.L,ro,msize=512000,cache=loose ro init=$root/lab/init.sh panic=-1 labcp=$out:$cache/kotlin-stdlib-1.9.25.jar" \
  < /dev/null | tr -d '\r' | tee "$log" | grep -E '^(PASS|FAIL|LAB|    )' || true
grep -q 'LAB: ALL PASSED' "$log"
