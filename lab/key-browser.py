# SPDX-License-Identifier: GPL-3.0-only
"""A website that uses the security key through a real browser. key-browser.py <firefox or chromium>"""
import atexit, http.server, json, os, queue, socket, subprocess, sys, tempfile, threading, time
PAGE = """<!doctype html><title>key</title><script>
const say = (n, ok) => fetch('/say', {method: 'POST', body: JSON.stringify([n, ok])});
const random = n => crypto.getRandomValues(new Uint8Array(n));
const same = (a, b) => a.byteLength === b.byteLength && new Uint8Array(a).every((x, i) => x === new Uint8Array(b)[i]);
function raw(der) { // the two numbers of a signature, each 32 bytes long
  const d = new Uint8Array(der); let at = 2; const out = new Uint8Array(64);
  for (let i = 0; i < 2; i++) { const n = d[at + 1], v = d.slice(at + 2, at + 2 + n), w = v[0] ? v : v.slice(1); out.set(w, 32 * i + 32 - w.length); at += 2 + n; }
  return out;
}
async function proves(made, got, challenge) {
  const key = await crypto.subtle.importKey('spki', made.response.getPublicKey(), {name: 'ECDSA', namedCurve: 'P-256'}, false, ['verify']);
  const client = got.response.clientDataJSON, hash = new Uint8Array(await crypto.subtle.digest('SHA-256', client)), auth = new Uint8Array(got.response.authenticatorData);
  const all = new Uint8Array(auth.length + 32); all.set(auth); all.set(hash, auth.length);
  return (auth[32] & 5) === 5 && await crypto.subtle.verify({name: 'ECDSA', hash: 'SHA-256'}, key, raw(got.response.signature), all);
}
const making = (id, more, exclude = []) => ({publicKey: {challenge: random(32), rp: {name: 'Lab'}, user: {id, name: 'me@lab', displayName: 'Me'}, timeout: 20000, excludeCredentials: exclude,
  pubKeyCredParams: [{type: 'public-key', alg: -7}, {type: 'public-key', alg: -257}], ...more}});
const asking = allow => ({publicKey: {challenge: random(32), timeout: 20000, allowCredentials: allow, userVerification: 'required'}});
(async () => {
  for (let i = 0; i < 100 && !document.hasFocus(); i++) { window.focus(); await new Promise(r => setTimeout(r, 100)); }
  try {
    if (!document.hasFocus()) throw new Error('the page never comes to the front');
    const one = await navigator.credentials.create(making(random(16), {attestation: 'direct'}));
    await say('registers', one.response.getPublicKeyAlgorithm() === -7);
    const mine = {type: 'public-key', id: one.rawId}, others = [1, 2, 3].map(() => ({type: 'public-key', id: random(48)}));
    let ask = asking([mine]), got = await navigator.credentials.get(ask);
    await say('signs in, and the signature is right', await proves(one, got, ask));
    ask = asking([...others, mine]); got = await navigator.credentials.get(ask);
    await say('finds the right one among several', same(got.rawId, one.rawId) && await proves(one, got, ask));
    let why = ''; try { await navigator.credentials.create(making(random(16), {}, [...others, mine])); } catch (e) { why = e.name; }
    await say('not twice for one account: ' + why, why === 'InvalidStateError');
    const user = random(16), two = await navigator.credentials.create(making(user, {authenticatorSelection: {residentKey: 'required', userVerification: 'required'}}));
    ask = asking([]); got = await navigator.credentials.get(ask);
    await say('a passkey, without a name typed', same(got.response.userHandle, user) && await proves(two, got, ask));
  } catch (e) { await say(e.name + ': ' + e.message, false); }
  await say('end', true);
})();
</script>"""
said = queue.Queue()
class Site(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200); self.send_header("Content-Type", "text/html"); self.end_headers(); self.wfile.write(PAGE.encode())
    def do_POST(self):
        said.put(json.loads(self.rfile.read(int(self.headers["Content-Length"])))); self.send_response(204); self.end_headers()
    def log_message(self, *a): pass
server = http.server.ThreadingHTTPServer(("127.0.0.1", 8765), Site); threading.Thread(target=server.serve_forever, daemon=True).start()
home = tempfile.mkdtemp(); site = "http://localhost:8765/"
if "firefox" in sys.argv[1].lower():
    open(home + "/user.js", "w").write("".join(f'user_pref("{n}", {v});\n' for n, v in {
        "browser.shell.checkDefaultBrowser": "false", "focusmanager.testmode": "true", "datareporting.policy.dataSubmissionEnabled": "false", "toolkit.telemetry.reportingpolicy.firstRun": "false", "app.update.enabled": "false",
        "security.webauth.webauthn_testing_allow_direct_attestation": "true", "browser.aboutwelcome.enabled": "false", "layers.acceleration.disabled": "true"}.items()))
    command = ["-headless", "-no-remote", "-marionette", "-profile", home]
else:
    command = ["--no-sandbox", "--headless", "--disable-gpu", "--disable-dev-shm-usage", "--no-zygote", "--user-data-dir=" + home, "--remote-debugging-port=9999", site]
browser = subprocess.Popen([sys.argv[1]] + command, stdout=open("/tmp/browser.txt", "w"), stderr=subprocess.STDOUT, env={**os.environ, "HOME": home, "MOZ_DISABLE_CONTENT_SANDBOX": "1", "MOZ_REMOTE_ALLOW_SYSTEM_ACCESS": "1"})
def front(tries=600):
    """Firefox answers a website only in the window in front, and without a screen nothing is in front until it is told so."""
    for _ in range(tries):
        try: wire = socket.create_connection(("127.0.0.1", 2828)); break
        except OSError: time.sleep(0.1)
    def answer():
        size = b""
        while (c := wire.recv(1)) != b":": size += c
        text = b""
        while len(text) < int(size): text += wire.recv(int(size) - len(text))
        return json.loads(text)
    def ask(number, name, **more):
        text = json.dumps([0, number, name, more]).encode(); wire.sendall(str(len(text)).encode() + b":" + text); got = answer()
        if got[2]: raise SystemExit(f"{name}: {got[2]}")
    answer(); ask(1, "WebDriver:NewSession"); ask(2, "Marionette:SetContext", value="chrome")
    ask(3, "WebDriver:ExecuteScript", script="Services.focus.activeWindow = window;", args=[])
    ask(4, "Marionette:SetContext", value="content"); ask(5, "WebDriver:Navigate", url=site)
    return wire
atexit.register(browser.kill)
wire = front() if "-marionette" in command else None
good = True
try:
    while True:
        name, ok = said.get(timeout=100)
        if name == "end": break
        print("ok  " if ok else "BAD ", name, flush=True); good = good and ok
except queue.Empty:
    good = False; print("the browser says nothing:", open("/tmp/browser.txt").read()[-1500:])
sys.exit(0 if good else 1)
