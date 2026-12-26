#!/bin/bash
# First process of the test machine. Its disk is this computer's own, read-only.
lab=$(cd "$(dirname "$0")" && pwd)
export PATH=$lab/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/tmp LANG=C.UTF-8
mount -t proc proc /proc; mount -t sysfs sys /sys; mount -t devtmpfs dev /dev 2>/dev/null
mount -t tmpfs tmp /tmp; mount -t tmpfs run /run
# Android has ConfigFS at /config.
mount -t configfs cfg /config
mount -t debugfs dbg /sys/kernel/debug
# The computer and the phone of the camera test talk over the machine's own network.
python3 -I -c 'import fcntl, socket, struct; fcntl.ioctl(socket.socket(), 0x8914, struct.pack("16sH22x", b"lo", 1))'
classes=$(sed 's/.*labcp=\([^ :]*\).*/\1/' /proc/cmdline)
java -Dlab.dir="$lab" -Dlab.minutes="$(sed -n "s/.*labminutes=\([0-9]*\).*/\1/p" /proc/cmdline)" -Dlab.boot="$(sed -n "s/.*labboot=\([^ ]*\).*/\1/p" /proc/cmdline)" -Dlab.browser="$(sed -n "s/.*labbrowser=\([^ ]*\).*/\1/p" /proc/cmdline)" -Dlab.programs="$classes/lib/x86_64" -Dlab.frames="$classes/frames" -Dlab.part="$(sed "s/.*labpart=\([a-z]*\).*/\1/" /proc/cmdline)" -Xshare:auto -XX:-TieredCompilation -cp "$(sed 's/.*labcp=\([^ ]*\).*/\1/' /proc/cmdline)" app.plugas.lab.LabTest 2>&1
echo o > /proc/sysrq-trigger
sleep 5
