#!/bin/bash
# Starts a second virtual computer from the phone in the first one: its firmware reads the drive, and
# understands the keyboard, long before a system runs. The cable between them is QEMU's own (usbredir).
# Needs what lab/run.sh needs, and: apt install usbredirect grub-pc-bin grub-efi-amd64-bin grub-common xorriso mtools ovmf busybox-static
# Usage: lab/boot.sh <bzImage from lab/build-kernel.sh>
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); at=$root/build/boot; first=${LAB_PORT:-4700}
mkdir -p "$at/tree/boot/grub" "$at/start/bin"
install -m 755 "$(command -v busybox)" "$at/start/bin/busybox"
cat > "$at/start/init" <<'S'
#!/bin/busybox sh
b=/bin/busybox; $b mkdir -p /proc /sys /dev /mnt; $b mount -t proc p /proc; $b mount -t sysfs s /sys; $b mount -t devtmpfs d /dev
exec > /dev/ttyS0 2>&1
echo "LINUX RUNS"
for i in $($b seq 60); do for d in /dev/sr* /dev/sd?; do $b mount -t iso9660 -o ro $d /mnt 2>/dev/null && break 2; done; $b sleep 1; done
echo "LINUX READ $($b sha256sum /mnt/big)"; echo "LINUX DONE"; while :; do $b sleep 9; done
S
chmod 755 "$at/start/init"; (cd "$at/start"; find . | cpio -o -H newc --quiet | gzip) > "$at/tree/start.gz"
cp "$1" "$at/tree/linux"; [ -s "$at/tree/big" ] || head -c 4000000 /dev/urandom > "$at/tree/big"
image() {
  cat > "$at/tree/boot/grub/grub.cfg" <<S
serial --unit=0 --speed=115200
terminal_output serial
terminal_input console serial
echo "$1 STARTS on \$grub_platform"
sha256sum /big
while true; do
  echo "SAY SOMETHING"
  read line
  echo "HEARD [\$line]"
  if [ "\$line" = "linux" ]; then linux /linux console=ttyS0 quiet; initrd /start.gz; boot; fi
done
S
  grub-mkrescue -quiet -o "$2" "$at/tree" 2> "$at/mkrescue.txt" || { cat "$at/mkrescue.txt"; exit 1; }
}
image PHONE "$at/phone.iso"; image OWN "$at/own.iso"
sha256sum "$at/tree/big" | cut -c1-64 > "$at/sum"

computer() {
  timeout 900 qemu-system-x86_64 -M q35 -m 512 -display none -S -no-user-config -nic none "$@" \
    -chardev socket,id=cable,host=127.0.0.1,port=$first,reconnect=1 -device usb-redir,chardev=cable,bus=usb.0,bootindex=1 \
    -chardev socket,id=words,host=127.0.0.1,port=$((first + 1)),reconnect=1 -serial chardev:words \
    -chardev socket,id=hand,host=127.0.0.1,port=$((first + 2)),reconnect=1 -mon chardev=hand,mode=readline >> "$at/computer.txt" 2>&1 || true
}
: > "$at/computer.txt"
{
  # An old computer that starts from its own disk, one that starts from the phone, and a new one.
  computer -device usb-ehci,id=usb -drive "file=$at/own.iso,format=raw,if=none,id=own,readonly=on" -device ide-cd,drive=own,bootindex=2
  computer -device usb-ehci,id=usb
  cp /usr/share/OVMF/OVMF_VARS_4M.fd "$at/vars.fd"
  computer -device qemu-xhci,id=usb -drive if=pflash,format=raw,readonly=on,file=/usr/share/OVMF/OVMF_CODE_4M.fd -drive "if=pflash,format=raw,file=$at/vars.fd"
} & others=$!
trap 'kill $others 2>/dev/null || true' EXIT
forward=$(for i in 0 1 2; do printf ',hostfwd=tcp:127.0.0.1:%d-:%d' $((first + i)) $((4000 + i)); done)
LAB_PART=boot LAB_BOOT=$at LAB_NIC="user,model=e1000,restrict=on$forward" LAB_SECONDS=${LAB_SECONDS:-1500} "$root/lab/run.sh" "$1"
