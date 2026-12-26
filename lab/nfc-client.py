# SPDX-License-Identifier: GPL-3.0-only
"""The other end of lab/nfc.sh: nfcpy and ndeflib read the tag, python-fido2 uses the key, both as over a reader."""
import os, subprocess, sys, threading, time, types
# Parts of those libraries that only a real reader needs.
sys.modules.setdefault("pyDes", types.ModuleType("pyDes"))
for name, what in {"smartcard": "System", "smartcard.CardConnection": "CardConnection", "smartcard.CardConnectionDecorator": "CardConnectionDecorator", "smartcard.pcsc": None, "smartcard.pcsc.PCSCExceptions": "ListReadersException"}.items():
    module = sys.modules[name] = types.ModuleType(name)
    if what: setattr(module, what, type(what, (Exception,), {}))
import ndef
from nfc.tag.tt4 import Type4Tag, Type4TagCommandError
from fido2.attestation import PackedAttestation
from fido2.ctap import CtapError
from fido2.ctap2 import Ctap2
from fido2.pcsc import CtapPcscDevice

class Phone:
    def __init__(self, *what):
        self.p = subprocess.Popen(sys.argv[1:] + list(what), stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    def tell(self, b): self.p.stdin.write(bytes(b).hex() + "\n"); self.p.stdin.flush()
    def ask(self, b):
        self.tell(b); return bytes.fromhex(self.p.stdout.readline())
    # What pyscard offers.
    def connect(self): pass
    def disconnect(self): pass
    def getATR(self): return []
    def transmit(self, apdu, protocol=None):
        assert len(apdu) <= 261, "longer than a reader sends"
        r = self.ask(apdu); assert len(r) <= 258, len(r); return list(r[:-2]), r[-2], r[-1]
    def end(self): self.p.stdin.close(); assert self.p.wait(10) == 0

def reader(phone, long=False):
    t = Type4Tag.__new__(Type4Tag); t._extended_length_support = long; t._ndef = None; t.transceive = lambda d, timeout=None: bytearray(phone.ask(d)); return t
def read(phone, long=False):
    n = Type4Tag.NDEF(reader(phone, long)); data = n._read_ndef_data(); assert data and n._readable and not n._writeable
    return list(ndef.message_decoder(bytes(data)))
def done(what): print("PASS", what)

for address in ["https://example.com/a?b=1", "http://www.example.com", "tel:+60123456789", "geo:3.1,101.7", "https://例子.example/" + "长" * 600]:
    p = Phone("link", address)
    for long in (False, True):
        r, = read(p, long); assert r.type == "urn:nfc:wkt:U" and address in (r.uri, r.iri), r
    p.end()
done("a reader reads the address, short and long")
p = Phone("card", "小明, Test; 2", "+60123456789", "me@example.com", "A \\ B", "https://example.com")
card, address = read(p)
assert card.type == "text/vcard" and address.iri == "https://example.com"
assert card.data.decode() == "BEGIN:VCARD\r\nVERSION:3.0\r\nN:;小明\\, Test\\; 2;;;\r\nFN:小明\\, Test\\; 2\r\nORG:A \\\\ B\r\nTEL;TYPE=CELL:+60123456789\r\nEMAIL:me@example.com\r\nURL:https://example.com\r\nEND:VCARD\r\n", card.data
done("a reader reads the card, and an address for those that read no cards")
t = reader(p)
try: t.send_apdu(0, 0xD6, 0, 0, b"\0\0"); raise AssertionError("written")
except Type4TagCommandError: pass
for _ in range(3000): r = p.ask(os.urandom(1 + os.urandom(1)[0] % 40)); assert 2 <= len(r) <= 258
assert len(read(p)) == 2; p.end()
done("it can't be written, and 3000 pieces of noise change nothing")

p = Phone("key"); mood = lambda m: p.tell(bytes([m]))
H = os.urandom(32); ES = [{"type": "public-key", "alg": -7}]; ME = {"id": b"me", "name": "me"}
for again in (True, False):
    dev = CtapPcscDevice(p, "phone"); dev.use_nfcctap_getresponse = again; ctap = Ctap2(dev); seen = []
    a = ctap.make_credential(H, {"id": "example.com", "name": ""}, ME, ES, options={"rk": True}, on_keepalive=seen.append)
    PackedAttestation().verify(a.att_stmt, a.auth_data, H); assert bool(seen) == again
    s = ctap.get_assertion("example.com", H, [{"type": "public-key", "id": os.urandom(32)}] * 20 + [{"type": "public-key", "id": a.auth_data.credential_data.credential_id}]); s.verify(H, a.auth_data.credential_data.public_key)
    done("python-fido2 registers and signs in, " + ("asking again and again" if again else "waiting for the one answer"))
dev.use_nfcctap_getresponse = True; mood(2); event = threading.Event(); threading.Timer(1, event.set).start(); t = time.time()
try: ctap.get_assertion("example.com", H, event=event); raise AssertionError("signed")
except CtapError as e: assert e.code == CtapError.ERR.KEEPALIVE_CANCEL and time.time() - t < 3
done("cancelled by the other end")
# Taken away in the middle of a question and held there again.
threading.Timer(0.5, lambda: None).start(); p.ask(bytes.fromhex("80108000") + bytes([1]) + b"\x04"); dev.connect(); mood(0)
assert ctap.get_assertion("example.com", H).user["id"] == b"me"
for _ in range(3000): p.ask(bytes([0x80, 0x11]) + os.urandom(3)) if os.urandom(1)[0] % 2 else p.ask(b"\x00" + os.urandom(6))
dev.connect(); assert "FIDO_2_0" in Ctap2(dev).info.versions; p.end()
done("taken away and back, and noise")
print("NFC: ALL PASSED")
