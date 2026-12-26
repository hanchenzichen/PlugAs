#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Plays the computer's part of a wireless screen the way Windows does it: the same questions in the same
order, then 1080p with 60 pictures a second and sound. Needs GStreamer with its good, bad and ugly plugins.
Usage: screen-source.py <own address> <port> <seconds> <packets lost of 1000> [HID or PLACES: the kind of touch it wants]. Prints what the screen answered wrongly."""
import random, re, socket, subprocess, sys, threading, time

HOST, port, seconds, loss = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
ASKED = """wfd_video_formats wfd_audio_codecs wfd_client_rtp_ports wfd_display_edid wfd_connector_type wfd_uibc_capability
wfd_idr_request_capability wfd_content_protection wfd2_rotation_capability wfd2_video_formats wfd2_audio_codecs wfd2_video_stream_control
intel_friendly_name intel_sink_manufacturer_name intel_sink_model_name intel_sink_version intel_sink_device_URL
microsoft_latency_management_capability microsoft_format_change_capability microsoft_diagnostics_capability microsoft_cursor
microsoft_rtcp_capability microsoft_video_formats microsoft_max_bitrate microsoft_multiscreen_projection microsoft_audio_mute
microsoft_color_space_conversion""".split()
LPCM = "audio/x-lpcm,width=16,rate=48000,channels=2,dynamic_range=0,emphasis=(boolean)false,mute=(boolean)false"
bad = 0


def check(ok, what):
    global bad
    if not ok:
        bad += 1
        print("WRONG", what, flush=True)


server = socket.socket(); server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); server.bind((HOST, port)); server.listen()
c, (peer, _) = server.accept(); c.settimeout(10); f = c.makefile("rb"); lock = threading.Lock(); number = 0


def read():
    line = f.readline()
    if not line:
        return None
    first, headers = line.decode().strip(), {}
    while (l := f.readline().strip()):
        k, v = l.decode().split(":", 1); headers[k.lower()] = v.strip()
    return first, headers, f.read(int(headers.get("content-length", 0))).decode()


def say(first, headers, body=""):
    if body:
        headers["Content-Length"] = len(body); headers["Content-Type"] = "text/parameters"
    with lock:
        c.sendall((first + "\r\n" + "".join("%s: %s\r\n" % h for h in headers.items()) + "\r\n" + body).encode())


def ask(method, target, body="", more=()):
    global number
    number += 1
    say("%s %s RTSP/1.0" % (method, target), {"CSeq": number, **dict(more)}, body)
    r = read(); check(r and r[0] == "RTSP/1.0 200 OK" and r[1].get("cseq") == str(number), (method, r)); return r


ask("OPTIONS", "*", more=[("Require", "org.wfa.wfd1.0")])
r = read(); check(r[0] == "OPTIONS * RTSP/1.0" and "org.wfa.wfd1.0" in r[1].get("require", ""), r)
say("RTSP/1.0 200 OK", {"CSeq": r[1]["cseq"], "Public": "org.wfa.wfd1.0, SETUP, TEARDOWN, PLAY, PAUSE, GET_PARAMETER, SET_PARAMETER", "Server": "MSMiracastSource/10.00.19041.0000"})
r = ask("GET_PARAMETER", "rtsp://localhost/wfd1.0", "".join(a + "\r\n" for a in ASKED))
answers = dict(l.split(": ", 1) for l in r[2].splitlines())
check(set(answers) == set(ASKED), set(ASKED) ^ set(answers))
v = answers["wfd_video_formats"].split(", ")[0].split()
check(len(v) == 13 and int(v[4], 16) & 0x100, answers["wfd_video_formats"]); check("LPCM 00000002" in answers["wfd_audio_codecs"], answers["wfd_audio_codecs"])
udp = int(re.match(r"RTP/AVP/UDP;unicast (\d+) 0 mode=play", answers["wfd_client_rtp_ports"])[1])
ask("SET_PARAMETER", "rtsp://localhost/wfd1.0", "wfd_video_formats: 00 00 02 10 00000100 00000000 00000000 00 0000 0000 00 none none\r\nwfd_audio_codecs: LPCM 00000002 00\r\n"
    "wfd_presentation_URL: rtsp://%s/wfd1.0/streamid=0 none\r\nwfd_client_rtp_ports: RTP/AVP/UDP;unicast %d 0 mode=play\r\n" % (HOST, udp))
def fingers(back):
    """Says what the screen's fingers do, one line each, and complains about whatever the standard doesn't allow."""
    t, _ = back.accept(); g = t.makefile("rb"); known = None; held = {}
    while (head := g.read(4)):
        check(head[0] == 0 and head[1] == (touch == "HID"), head); n = int.from_bytes(head[2:], "big"); b = g.read(n - 4); check(n % 2 == 0 and len(b) == n - 4, n)
        if touch == "HID":
            check(b[:2] == b"\1\3" and b[2] < 2, b[:3]); size = int.from_bytes(b[3:5], "big"); check(size in (n - 9, n - 10), (size, n)); r = b[5:5 + size]
            if b[2]:
                check(r[:4] == b"\5\x0d\x09\x04", r[:4]); known = r; continue
            check(known and r[0] == 1 and len(r) == 34, r)
            for i in range(r[-1]): held[r[2 + 6 * i]] = r[1 + 6 * i]
        else:
            check(int.from_bytes(b[1:3], "big") == 1 + 5 * b[3] and b[0] < 3, b)
            for i in range(b[3]):
                held[b[4 + 5 * i]] = b[0] != 1; check(int.from_bytes(b[5 + 5 * i:7 + 5 * i], "big") < 1920 and int.from_bytes(b[7 + 5 * i:9 + 5 * i], "big") < 1080, b)
        print("touch: " + ("finger" if any(held.values()) else "all up"), flush=True)
    print("touch: " + ("STUCK" if any(held.values()) else "all up"), flush=True)


touch = sys.argv[5] if len(sys.argv) > 5 else ""
if touch:
    check("HIDC" in answers["wfd_uibc_capability"] and "port=none" in answers["wfd_uibc_capability"], answers["wfd_uibc_capability"])
    back = socket.socket(); back.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); back.bind((HOST, 40000)); back.listen(); threading.Thread(target=fingers, args=(back,), daemon=True).start()
    deaf = socket.socket(); deaf.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); deaf.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096); deaf.bind((HOST, 40001)); deaf.listen()
    ask("SET_PARAMETER", "rtsp://localhost/wfd1.0", "wfd_uibc_capability: input_category_list=%s;%s;port=40000\r\nwfd_uibc_setting: enable\r\n" % (("HIDC", "generic_cap_list=none;hidc_cap_list=MultiTouch/USB") if touch == "HID" else ("GENERIC", "generic_cap_list=SingleTouch, MultiTouch;hidc_cap_list=none")))
else:
    check(answers["wfd_uibc_capability"] == "none", answers["wfd_uibc_capability"])
ask("SET_PARAMETER", "rtsp://localhost/wfd1.0", "wfd_trigger_method: SETUP\r\n")
r = read(); check(r[0] == "SETUP rtsp://%s/wfd1.0/streamid=0 RTSP/1.0" % HOST and "client_port=%d" % udp in r[1]["transport"], r)
say("RTSP/1.0 200 OK", {"CSeq": r[1]["cseq"], "Session": "1023620112;timeout=30", "Transport": "RTP/AVP/UDP;unicast;client_port=%d;server_port=62908" % udp})
r = read(); check(r[0].startswith("PLAY ") and r[1].get("session") == "1023620112", r)
say("RTSP/1.0 200 OK", {"CSeq": r[1]["cseq"], "Session": "1023620112;timeout=30", "Range": "npt=now-"})

tap = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); tap.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 8 << 20); tap.bind(("127.0.0.1", 0)); tap.settimeout(1)
play = subprocess.Popen(("gst-launch-1.0 -q mpegtsmux name=m alignment=7 ! rtpmp2tpay ! udpsink host=127.0.0.1 port=%d sync=false "
    "videotestsrc is-live=true pattern=ball ! video/x-raw,width=1920,height=1080,framerate=60/1 ! timeoverlay ! x264enc tune=zerolatency speed-preset=ultrafast bitrate=12000 key-int-max=60 threads=2 ! video/x-h264,profile=constrained-baseline,stream-format=byte-stream,alignment=au ! h264parse config-interval=-1 ! m. "
    "audiotestsrc is-live=true freq=1000 samplesperbuffer=480 ! audio/x-raw,rate=48000,channels=2,format=S16BE ! "
    "capssetter join=false replace=true caps=LPCM ! LPCM ! m." % tap.getsockname()[1]).replace("LPCM", LPCM).split())
end = time.time() + seconds; dropped = sent = fresh = 0; c.settimeout(None)


def listen():
    global fresh, end
    while (r := read()):
        if r[0].startswith("SET_PARAMETER"): fresh += "wfd_idr_request" in r[2]
        if r[0].startswith("RTSP"): continue
        say("RTSP/1.0 200 OK", {"CSeq": r[1]["cseq"]})
        if r[0].startswith("TEARDOWN"): print("the screen said goodbye", flush=True); end = 0


threading.Thread(target=listen, daemon=True).start()
out = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); out.bind((HOST, 0)); held = None; random.seed(1)
while time.time() < end:
    try: p = tap.recv(65536)
    except TimeoutError: continue
    if random.random() * 1000 < loss: dropped += 1; continue
    # Now and then two packets swap places, as on a real network.
    if held is None and random.random() < 0.01: held = p; continue
    out.sendto(p, (peer, udp)); sent += 1
    if held: out.sendto(held, (peer, udp)); held = None; sent += 1
play.terminate()
if end: say("SET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0", {"CSeq": 99}, "wfd_trigger_method: TEARDOWN\r\n")
time.sleep(1)
print("sent %d packets, dropped %d, asked for a fresh picture %d times, %d wrong" % (sent, dropped, fresh, bad))
