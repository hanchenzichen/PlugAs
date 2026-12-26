# SPDX-License-Identifier: GPL-3.0-only
"""Asks a security key what the standard allows and what it doesn't. key-client.py /dev/hidrawN [cancel]"""
import os, struct, sys, threading, time
from fido2.ctap import CtapError
from fido2.ctap2 import Ctap2
from fido2.hid import CTAPHID, CtapHidDevice
from fido2.hid.linux import get_descriptor, open_connection

path = sys.argv[1]
def device(): return CtapHidDevice(get_descriptor(path), open_connection(get_descriptor(path)))
H = os.urandom(32); ES = [{"type": "public-key", "alg": -7}]; ME = {"id": b"me", "name": "me", "displayName": "Me"}
def refused(what, code, ask):
    try: got = ask()
    except CtapError as e: assert e.code == code, f"{what}: {e.code!r} and not {code!r}"
    else: raise AssertionError(f"{what}: {got}")
    print(what, "->", code.name)
E = CtapError.ERR

if sys.argv[2:] == ["cancel"]:
    ctap = Ctap2(device()); event = threading.Event(); threading.Timer(1.5, event.set).start(); t = time.time()
    seen = []
    refused("cancelled", E.KEEPALIVE_CANCEL, lambda: ctap.make_credential(H, {"id": "example.com", "name": ""}, ME, ES, event=event, on_keepalive=seen.append))
    assert time.time() - t < 3 and 2 in [int(s) for s in seen], seen
    sys.exit()

dev = device(); ctap = Ctap2(dev)
assert dev.ping(b"x" * 7000) == b"x" * 7000
a = ctap.make_credential(H, {"id": "example.com", "name": "Bank"}, ME, ES, options={"rk": True})
assert a.auth_data.is_user_verified() and a.auth_data.is_user_present() and a.att_stmt["alg"] == -7
from fido2.attestation import PackedAttestation
PackedAttestation().verify(a.att_stmt, a.auth_data, H)
cred = a.auth_data.credential_data; me = {"type": "public-key", "id": cred.credential_id}
s = ctap.get_assertion("example.com", H); s.verify(H, cred.public_key); assert s.user["id"] == b"me"
silent = ctap.get_assertion("example.com", H, [me], options={"up": False})
assert not silent.auth_data.is_user_present()
try: silent.verify(H, cred.public_key)
except Exception: print("without a finger: found, but signs nobody in")
else: raise AssertionError("signed in without a finger")
other = {"type": "public-key", "id": os.urandom(32)}
refused("another site", E.NO_CREDENTIALS, lambda: ctap.get_assertion("example.co", H, [me]))
refused("unknown key, silently", E.NO_CREDENTIALS, lambda: ctap.get_assertion("example.com", H, [other], options={"up": False}))
refused("registered already", E.CREDENTIAL_EXCLUDED, lambda: ctap.make_credential(H, {"id": "example.com", "name": ""}, ME, ES, exclude_list=[other, me]))
refused("another algorithm", E.UNSUPPORTED_ALGORITHM, lambda: ctap.make_credential(H, {"id": "example.com", "name": ""}, ME, [{"type": "public-key", "alg": -257}]))
refused("wipe", E.OPERATION_DENIED, ctap.reset)
refused("a site that is no address", E.INVALID_PARAMETER, lambda: ctap.get_assertion("exam\u202eple.com", H))
def raw(data):
    r = dev.call(CTAPHID.CBOR, data)
    if r[0]: raise CtapError(r[0])
    return r
refused("nonsense", E.INVALID_CBOR, lambda: raw(b"\x01\xbf\xff"))
refused("a list that claims a million parts", E.INVALID_CBOR, lambda: raw(b"\x02\x9a\x00\x0f\x42\x40"))
refused("a wrong command", E.INVALID_COMMAND, lambda: raw(b"\x66"))
try: dev.call(0x03, b"\0" * 7); raise AssertionError("old messages")
except CtapError as e: assert e.code == E.INVALID_COMMAND

# Straight on the wire: two programs at once, packets out of order, wrong channels, and plain noise.
fd = os.open(path, os.O_RDWR)
def tell(p): os.write(fd, b"\0" + p.ljust(64, b"\0"))
def hear(channel, want):
    end = time.time() + 5
    while time.time() < end:
        p = os.read(fd, 64)
        if p[:4] == channel and p[4] & 0x7F == want: return p
    raise AssertionError("no answer")
ALL = b"\xff" * 4
def channel():
    n = os.urandom(8); tell(ALL + b"\x86\0\x08" + n)
    while True:
        p = hear(ALL, 6)
        if p[7:15] == n: return p[15:19]
one, two = channel(), channel(); assert one != two
def fails(ch, code): assert hear(ch, 0x3F)[7] == code, "wrong error"
tell(b"\x12\x34\x56\x78\x81\0\x01"); fails(b"\x12\x34\x56\x78", 0x0B)
tell(one + b"\x81\0\xff"); tell(two + b"\x81\0\x01"); fails(two, 0x06)
tell(one + b"\x05"); fails(one, 0x04)
tell(one + b"\x81\0\xff"); fails(one, 0x05)
tell(one + b"\x81\xff\xff"); fails(one, 0x03)
for _ in range(3000): tell(os.urandom(64))
tell(two + b"\x81\0\x03abc"); assert hear(two, 1)[7:10] == b"abc"
print("wrong channels, wrong order, too slow, too long and 3000 packets of noise: all answered or ignored")
