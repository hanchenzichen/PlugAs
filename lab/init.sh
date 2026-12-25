#!/bin/bash
# First process of the test machine. Its disk is this computer's own, read-only.
lab=$(dirname "$0")
export PATH=$lab/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/tmp LANG=C.UTF-8
mount -t proc proc /proc; mount -t sysfs sys /sys; mount -t devtmpfs dev /dev 2>/dev/null
mount -t tmpfs tmp /tmp; mount -t tmpfs run /run
# Android has ConfigFS at /config.
mount -t configfs cfg /config
java -Dlab.part="$(sed "s/.*labpart=\([a-z]*\).*/\1/" /proc/cmdline)" -Xshare:auto -XX:TieredStopAtLevel=1 -cp "$(sed 's/.*labcp=\([^ ]*\).*/\1/' /proc/cmdline)" app.plugas.lab.LabTest 2>&1
echo o > /proc/sysrq-trigger
sleep 5
