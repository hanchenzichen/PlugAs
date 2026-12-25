#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Somebody who should not be heard, for lab/ScreenLab.kt.
Usage: screen-stranger.py <own address> <the screen's address> <port> <seconds>   sends packets that look like a picture
       screen-stranger.py deaf <own address>                                      takes a connection and never reads from it"""
import socket, sys, time

if sys.argv[1] == "deaf":
    s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
    s.bind((sys.argv[2], 7236)); s.listen(); c = s.accept(); time.sleep(60)
else:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.bind((sys.argv[1], 0)); end = time.time() + float(sys.argv[4]); n = 0
    while time.time() < end:
        s.sendto(b"\x80\x21" + n.to_bytes(2, "big") + b"STRANGER" * 160, (sys.argv[2], int(sys.argv[3]))); n = (n + 1) % 65536; time.sleep(0.001)
