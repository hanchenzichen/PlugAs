#!/bin/bash
# Runs PlugAs' root helper against a real Linux kernel in a virtual machine that is phone and
# computer at once. Nothing on this computer is changed.
# Needs: apt install qemu-system-x86 dosfstools python3 v4l-utils alsa-utils ffmpeg, what tools/build-native.sh needs, a JDK, an empty folder /config, and tools/run-tests.sh run once.
# Usage: lab/run.sh <bzImage from lab/build-kernel.sh>...   Several kernels run two at a time (LAB_JOBS=2).
#        LAB_PART=wireless lab/run.sh ...                   Only what goes over Bluetooth.
#        LAB_PART=camera lab/run.sh ...                     Only the camera, which "all" leaves out. cameraone and cameratwo are its halves.
#        LAB_PART=room lab/run.sh ...                       A phone whose kernel holds only one gadget. It has to restart at the end.
#        LAB_PART=sound lab/run.sh ...                      Only the sound card, which "all" leaves out too.
#        LAB_PART=key lab/run.sh ...                        Only the security key. Needs fido2-tools, openssh-client and the Python package fido2.
#                                                           With LAB_BROWSER=<firefox, the program itself> a website uses it too.
#        LAB_PART=ask lab/run.sh ...                        Only a computer that asks for reports, and a cable that goes meanwhile.
#        LAB_PART=input lab/run.sh ...                      The drawing tablet, the wheel, the knob and the receiver. Needs the Python packages pynmea2 and PySDL2, and libsdl2.
#        LAB_PART=print lab/run.sh ...                      The printer. Needs cups, cups-client, cups-filters, cups-ipp-utils, ipp-usb and poppler-utils.
#        LAB_PART=card lab/run.sh ...                       The card reader, light and motion. Needs pcscd, libccid, python3-pyscard and opensc.
#        LAB_PART=display lab/run.sh ...                    The screen on the cable. Needs libdrm-tests, weston, seatd and a kernel with the driver for such screens.
#        LAB_PART=long lab/run.sh ...                       Endurance: ten thousand keys, a hundred ejected drives, twenty plugs. Takes long.
#        LAB_PART=hour LAB_SECONDS=4500 lab/run.sh ...      The microphone for an hour, or LAB_MINUTES.
#        lab/boot.sh ...                                    Another computer starts from the phone. See there.
#        LAB_PART=protection lab/run.sh ...                 Only what docs/PROTECTION.md lists.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/lab
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$cache/kotlin-stdlib-1.9.25.jar" -d "$out" "$root/core/src/main/kotlin" "$root/lab"
"$root/tools/build-native.sh" "$out" > /dev/null; mkdir -p "$out/frames"
[ -s "$out/frames/b020.jpg" ] || {
  ffmpeg -loglevel error -y -f lavfi -i testsrc2=s=1280x720:r=30 -frames:v 40 -q:v 4 "$out/frames/a%03d.jpg"
  ffmpeg -loglevel error -y -f lavfi -i testsrc2=s=1920x1080:r=30 -frames:v 20 -q:v 3 "$out/frames/b%03d.jpg"
}

machine() {
  timeout "${LAB_SECONDS:-600}" qemu-system-x86_64 -M q35 -cpu max -accel kvm -accel tcg,thread=multi -smp 2 -m 3G -nographic -no-reboot ${LAB_NIC:+-nic "$LAB_NIC"} -kernel "$1" \
    -virtfs local,path=/,mount_tag=root,security_model=none,readonly=on,multidevs=remap \
    -append "console=ttyS0 quiet loglevel=${LAB_LOG:-4} root=root rootfstype=9p rootflags=trans=virtio,version=9p2000.L,ro,msize=512000,cache=loose ro init=$root/lab/init.sh panic=-1 labbrowser=${LAB_BROWSER:-} labminutes=${LAB_MINUTES:-60} labpart=${LAB_PART:-all}${LAB_BOOT:+ ip=10.0.2.15::10.0.2.2:255.255.255.0::eth0:off labboot=$LAB_BOOT}$([ "${LAB_PART:-}" = room ] && echo " libcomposite.one_gadget=1 oops=panic") labcp=$out:$cache/kotlin-stdlib-1.9.25.jar" \
    < /dev/null | stdbuf -oL tr -d '\r' > "$2" || true
}

running=0; n=0
for kernel in "$@"; do
  n=$((n + 1)); machine "$kernel" "$root/build/lab-${LAB_PART:-all}-$n.log" &
  running=$((running + 1))
  if [ $running -ge "${LAB_JOBS:-2}" ]; then wait -n; running=$((running - 1)); fi
done
wait
bad=0; n=0
for kernel in "$@"; do
  n=$((n + 1)); echo "== $kernel"
  grep -aE '^(PASS|FAIL|LAB|    )' "$root/build/lab-${LAB_PART:-all}-$n.log" || true
  grep -aq 'LAB: ALL PASSED' "$root/build/lab-${LAB_PART:-all}-$n.log" || bad=1
  # Otherwise that kernel is not like those phones, and what passed says nothing.
  if [ "${LAB_PART:-}" = room ]; then grep -aqE 'Kernel panic - not syncing: Fatal' "$root/build/lab-room-$n.log" && echo 'LAB: and it restarted, as those phones do' || bad=1; fi
done
exit $bad
