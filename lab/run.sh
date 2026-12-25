#!/bin/bash
# Runs PlugAs' root helper against a real Linux kernel in a virtual machine that is phone and
# computer at once. Nothing on this computer is changed.
# Needs: apt install qemu-system-x86 dosfstools, a JDK, an empty folder /config, and tools/run-tests.sh run once.
# Usage: lab/run.sh <bzImage from lab/build-kernel.sh>...   Several kernels run two at a time.
#        LAB_PART=wireless lab/run.sh ...                   Only what goes over Bluetooth.
#        LAB_PART=protection lab/run.sh ...                 Only what docs/PROTECTION.md lists.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/lab
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$cache/kotlin-stdlib-1.9.25.jar" -d "$out" "$root/core/src/main/kotlin" "$root/lab"

machine() {
  timeout "${LAB_SECONDS:-600}" qemu-system-x86_64 -M q35 -cpu max -accel kvm -accel tcg,thread=multi -smp 2 -m 3G -nographic -no-reboot -kernel "$1" \
    -virtfs local,path=/,mount_tag=root,security_model=none,readonly=on,multidevs=remap \
    -append "console=ttyS0 quiet loglevel=4 root=root rootfstype=9p rootflags=trans=virtio,version=9p2000.L,ro,msize=512000,cache=loose ro init=$root/lab/init.sh panic=-1 labpart=${LAB_PART:-all} labcp=$out:$cache/kotlin-stdlib-1.9.25.jar" \
    < /dev/null | stdbuf -oL tr -d '\r' > "$2" || true
}

running=0; n=0
for kernel in "$@"; do
  n=$((n + 1)); machine "$kernel" "$root/build/lab-$n.log" &
  running=$((running + 1))
  if [ $running -ge 2 ]; then wait -n; running=$((running - 1)); fi
done
wait
bad=0; n=0
for kernel in "$@"; do
  n=$((n + 1)); echo "== $kernel"
  grep -E '^(PASS|FAIL|LAB|    )' "$root/build/lab-$n.log" || true
  grep -q 'LAB: ALL PASSED' "$root/build/lab-$n.log" || bad=1
done
exit $bad
