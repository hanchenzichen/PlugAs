#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Draws codes with other people's encoders and spoils them the way a phone camera does.

Needs: pip install segno python-barcode pillow numpy
Usage: lab/scan-pictures.py <empty folder> [how many of each] [seed]; then lab/scan.sh <the folder>
"""
import io, os, random, sys
import barcode, numpy as np, segno
from barcode.writer import ImageWriter
from PIL import Image, ImageDraw, ImageFilter

out, many = sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 300
os.makedirs(out, exist_ok=True)
seed = int(sys.argv[3]) if len(sys.argv) > 3 else 1
rnd = random.Random(seed)
noise = np.random.default_rng(seed)
listing = open(os.path.join(out, "list.tsv"), "w", encoding="utf-8")
number = 0


def save(group, kind, text, image):
    global number
    number += 1
    image = image.convert("L")
    name = f"{number:05d}.raw"
    with open(os.path.join(out, name), "wb") as f:
        f.write(image.tobytes())
    print(group, name, image.width, image.height, kind, text.encode("utf-8").hex(), sep="\t", file=listing)


def qr(text, scale, **more):
    code = segno.make(text, micro=False, **more)
    data = io.BytesIO()
    code.save(data, kind="png", scale=scale, border=4)
    return Image.open(data).convert("L"), code


def words(n, letters="abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789/:?=&-_."):
    return "".join(rnd.choice(letters) for _ in range(n))


def slant(image, strength, size=(640, 480), fill=205, fit=0.8):
    """Puts the flat picture at a random angle and slant into a camera frame."""
    w, h = image.size
    angle = rnd.uniform(0, 2 * np.pi)
    spot = np.array([size[0] / 2 + rnd.uniform(-20, 20), size[1] / 2 + rnd.uniform(-20, 20)])
    zoom = min(size) * fit / np.hypot(w, h) * rnd.uniform(0.85, 1.1)
    turn = np.array([[np.cos(angle), -np.sin(angle)], [np.sin(angle), np.cos(angle)]])
    flat = (np.array([[0, 0], [w, 0], [w, h], [0, h]]) - [w / 2, h / 2]) * zoom
    tilt = np.array([rnd.uniform(-strength, strength), rnd.uniform(-strength, strength)]) / min(size)
    turned = flat @ turn.T
    corners = turned / (1 + turned @ tilt)[:, None] + spot
    rows, target = [], []
    for (x, y), (u, v) in zip(corners, [[0, 0], [w, 0], [w, h], [0, h]]):
        rows += [[x, y, 1, 0, 0, 0, -u * x, -u * y], [0, 0, 0, x, y, 1, -v * x, -v * y]]
        target += [u, v]
    k = np.linalg.solve(np.array(rows, float), np.array(target, float))
    # Drawn at double size and shrunk, which softens edges as a lens does.
    big = (size[0] * 2, size[1] * 2)
    k2 = [k[0] / 2, k[1] / 2, k[2], k[3] / 2, k[4] / 2, k[5], k[6] / 2, k[7] / 2]
    return image.transform(big, Image.Transform.PERSPECTIVE, k2, Image.Resampling.BICUBIC, fillcolor=fill).resize(size, Image.Resampling.BOX)


def camera(image, blur=1.0, grain=8.0):
    """Blur, a shadow across the picture, weak contrast and grain."""
    a = np.asarray(image.filter(ImageFilter.GaussianBlur(rnd.uniform(0, blur))), float)
    h, w = a.shape
    x, y = np.meshgrid(np.linspace(-1, 1, w), np.linspace(-1, 1, h))
    light = 0.75 + 0.25 * (x * rnd.uniform(-1, 1) + y * rnd.uniform(-1, 1))
    a = (a * rnd.uniform(0.6, 0.95) + rnd.uniform(5, 40)) * light + noise.normal(0, rnd.uniform(0, grain), a.shape)
    return Image.fromarray(np.clip(a, 0, 255).astype("uint8"))


def bars(kind, text, spread=0):
    code = barcode.get(kind, text, writer=ImageWriter())
    data = io.BytesIO()
    code.write(data, {"write_text": False, "module_width": 0.34, "quiet_zone": 4.5, "module_height": 18, "dpi": 300})
    image = Image.open(data).convert("L")
    if spread > 0:
        image = image.filter(ImageFilter.MinFilter(3))
    if spread < 0:
        image = image.filter(ImageFilter.MaxFilter(3))
    return image, code.get_fullcode()


def any_bars(spread=0):
    kind = rnd.choice(["ean13", "ean8", "upca", "code128"])
    if kind == "code128":
        text = rnd.choice([words(rnd.randint(4, 12)), "".join(rnd.choice("0123456789") for _ in range(rnd.randint(8, 20))), "SF" + str(rnd.randrange(10**12, 10**13))])
        # python-barcode 0.16 drops a leading 99 that stands alone, so the picture itself would be wrong.
        return ("CODE_128",) + bars(kind, "x" + text if text.startswith("99") else text, spread)
    digits = {"ean13": 12, "ean8": 7, "upca": 11}[kind]
    first = str(rnd.randint(1, 9)) if kind == "ean13" else str(rnd.randint(0, 9))
    text = first + "".join(rnd.choice("0123456789") for _ in range(digits - 1))
    image, full = bars(kind, text, spread)
    return ({"ean13": "EAN_13", "ean8": "EAN_8", "upca": "UPC_A"}[kind], image, full)


# Every size and level the standard knows.
for version in range(1, 41):
    for level in "LMQH":
        most = segno.make("x", version=version, error=level, boost_error=False).symbol_size(border=0)[0] ** 2 // 8
        text = None
        for n in range(max(1, int(most * {"L": 0.78, "M": 0.6, "Q": 0.42, "H": 0.32}[level])), 0, -max(1, most // 60)):
            try:
                text = words(n)
                image, _ = qr(text, 3, version=version, error=level, boost_error=False, mode="byte")
                break
            except segno.DataOverflowError:
                text = None
        if text:
            save("qr-all-sizes", "QR", text, image)

for text, more in [("01234567890123456789", {}), ("HELLO WORLD $%*+-./:", {}), ("你好，PlugAs！", {"encoding": "utf-8"}), ("点茗茶", {"mode": "kanji"}),
                   ("https://example.com/a?b=1&c=你好", {"encoding": "utf-8", "eci": True}), ("中文扫码", {"encoding": "gb18030"}), ("7", {}), ("12", {}), ("A", {})]:
    for scale in (2, 3, 8):
        try:
            save("qr-kinds", "QR", text, qr(text, scale, **more)[0])
        except Exception as e:
            print("skipped", text, e)

for i in range(many):
    text = words(rnd.randint(5, 90))
    image, code = qr(text, 8, error=rnd.choice("LMQ"))
    save("qr-camera", "QR", text, camera(slant(image, 0.45)))
for i in range(many // 3):
    text = words(rnd.randint(120, 400))
    image, code = qr(text, 8, error=rnd.choice("LM"))
    save("qr-large-camera", "QR", text, camera(slant(image, 0.25, size=(1280, 960), fit=0.95), blur=1.0))
for i in range(many // 3):
    text = words(rnd.randint(10, 60))
    image, _ = qr(text, 8, error="H")
    d = ImageDraw.Draw(image)
    c, r = image.width / 2, image.width * 0.09
    d.ellipse([c - r, c - r, c + r, c + r], fill=rnd.choice([0, 255, 120]))
    save("qr-with-logo", "QR", text, camera(slant(image, 0.3)))
for i in range(many):
    kind, image, text = any_bars(rnd.choice([-1, 0, 0, 1]))
    save("bars-camera", kind, text, camera(slant(image, 0.25, fit=1.0), blur=0.8, grain=6))
for i in range(many // 2):
    kind, image, text = any_bars()
    save("bars-flat", kind, text, image)

# Nothing to find here, and nothing may be found.
for i in range(many):
    pick = i % 4
    if pick == 0:
        image = Image.fromarray(noise.integers(0, 256, (480, 640), dtype="uint8"))
    elif pick == 1:
        image = Image.new("L", (640, 480), 230)
        d = ImageDraw.Draw(image)
        for y in range(10, 470, 18):
            d.text((10, y), words(100, "abcdefghij klmnop qrstuv wxyz ABCDEF 0123456789 "), fill=20)
    elif pick == 2:
        image = Image.new("L", (640, 480), 240)
        d = ImageDraw.Draw(image)
        x = 20
        while x < 620:
            w = rnd.choice([2, 4, 6, 8])
            d.rectangle([x, 60, x + w - 1, 420], fill=10)
            x += w + rnd.choice([2, 4, 6, 8])
    else:
        image = Image.fromarray((noise.integers(0, 2, (48, 64)) * 220 + 10).astype("uint8")).resize((640, 480), Image.Resampling.NEAREST)
    save("nothing", "-", "", camera(image) if i % 8 > 3 else image)
print(number, "pictures")
