#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Joins the virtual phone's USB port to the virtual computer's, both in this machine. The kernel
keeps the connection after this ends. Waits a while for the phone to have something plugged in."""
import errno, socket, sys, time

s = socket.socket(); s.bind(("127.0.0.1", 0)); s.listen()
a = socket.create_connection(s.getsockname()); b, _ = s.accept()
for x in (a, b):
    x.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)


def put(path, value):
    with open(path, "w") as f:
        f.write(value)


end = time.time() + 8
while True:
    try:
        put("/sys/devices/platform/usbip-vudc.0/usbip_sockfd", str(a.fileno()))
        break
    except OSError as e:
        if time.time() > end or e.errno == errno.EBADF:
            sys.exit("phone's side: %s" % e)
        time.sleep(0.05)
for port in range(8):
    try:
        # High speed, like a phone on a USB 2 cable.
        put("/sys/devices/platform/vhci_hcd.0/attach", "%d %d 65537 3" % (port, b.fileno()))
        sys.exit(0)
    except OSError as e:
        error = e
sys.exit("computer's side: %s" % error)
