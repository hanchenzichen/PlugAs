#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Writes core/.../Layouts.kt: what the keys type on Linux (xkeyboard-config) and on Windows (layouts-windows.txt).

A character is only used where both agree, so that text comes out right without asking which system the
computer runs. Where they differ, both answers are written down for people who do say which one it is.
Needs: apt install xkb-data libxkbcommon0        Usage: tools/layouts.py > <the Kotlin file>
"""
import ctypes, ctypes.util, os, re, unicodedata

X = ctypes.CDLL(ctypes.util.find_library("xkbcommon") or "libxkbcommon.so.0")
for f, res, args in [("xkb_context_new", "p", "i"), ("xkb_keymap_new_from_names", "p", "ppi"), ("xkb_state_new", "p", "p"),
                     ("xkb_state_update_mask", "i", "piiiiii"), ("xkb_state_key_get_one_sym", "u", "pu"), ("xkb_keysym_to_utf32", "u", "u"),
                     ("xkb_keymap_key_by_name", "u", "ps"), ("xkb_keymap_mod_get_index", "u", "ps"), ("xkb_keysym_get_name", "i", "upz")]:
    t = {"p": ctypes.c_void_p, "i": ctypes.c_int, "u": ctypes.c_uint32, "s": ctypes.c_char_p, "z": ctypes.c_size_t}
    getattr(X, f).restype, getattr(X, f).argtypes = t[res], [t[a] for a in args]


class Names(ctypes.Structure):
    _fields_ = [(n, ctypes.c_char_p) for n in ("rules", "model", "layout", "variant", "options")]


# The order of the keys has to match Layout.KEYS.
KEYS = ["TLDE"] + [f"AE{i:02d}" for i in range(1, 13)] + [f"AD{i:02d}" for i in range(1, 13)] + \
    [f"AC{i:02d}" for i in range(1, 12)] + ["BKSL", "LSGT"] + [f"AB{i:02d}" for i in range(1, 11)] + ["AE13", "AB11"]
DEAD = {"grave": 0x300, "acute": 0x301, "circumflex": 0x302, "tilde": 0x303, "macron": 0x304, "breve": 0x306, "abovedot": 0x307, "diaeresis": 0x308,
        "abovering": 0x30A, "doubleacute": 0x30B, "caron": 0x30C, "cedilla": 0x327, "ogonek": 0x328, "belowcomma": 0x326}
LAYOUTS = [
    ("US", "us", "", "English (US)"), ("US_INTL", "us", "intl", "English (US, international)"), ("UK", "gb", "", "English (UK)"),
    ("GERMAN", "de", "", "Deutsch"), ("SWISS_GERMAN", "ch", "", "Deutsch (Schweiz)"), ("FRENCH", "fr", "", "Français"),
    ("SWISS_FRENCH", "ch", "fr", "Français (Suisse)"), ("BELGIAN", "be", "", "Belge"), ("CANADIAN_FRENCH", "ca", "", "Français (Canada)"),
    ("SPANISH", "es", "", "Español"), ("LATIN_AMERICAN", "latam", "", "Español (Latinoamérica)"), ("PORTUGUESE", "pt", "", "Português"),
    ("BRAZILIAN", "br", "", "Português (Brasil)"), ("ITALIAN", "it", "", "Italiano"), ("DANISH", "dk", "", "Dansk"), ("NORWEGIAN", "no", "", "Norsk"),
    ("SWEDISH", "se", "", "Svenska"), ("FINNISH", "fi", "", "Suomi"), ("ICELANDIC", "is", "", "Íslenska"), ("POLISH", "pl", "", "Polski"),
    ("CZECH", "cz", "", "Čeština"), ("SLOVAK", "sk", "", "Slovenčina"), ("HUNGARIAN", "hu", "", "Magyar"), ("ROMANIAN", "ro", "std", "Română"),
    ("CROATIAN", "hr", "", "Hrvatski"), ("ESTONIAN", "ee", "", "Eesti"), ("TURKISH", "tr", "", "Türkçe"),
    ("JAPANESE", "jp", "", "日本語"), ("RUSSIAN", "ru", "", "Русский"), ("UKRAINIAN", "ua", "", "Українська"), ("GREEK", "gr", "", "Ελληνικά"),
]
NONE = "\u2400"
context = X.xkb_context_new(0)


def rows(layout, variant):
    names = Names(b"evdev", b"jp106" if layout == "jp" else b"abnt2" if layout == "br" else b"pc105", layout.encode(), variant.encode(), b"")
    keymap = X.xkb_keymap_new_from_names(context, ctypes.addressof(names), 0)
    assert keymap, layout
    shift, third = (1 << X.xkb_keymap_mod_get_index(keymap, m) for m in (b"Shift", b"Mod5"))
    for held in (0, shift, third, shift | third):
        state, row = X.xkb_state_new(keymap), ""
        X.xkb_state_update_mask(state, held, 0, 0, 0, 0, 0)
        for key in KEYS:
            code = X.xkb_keymap_key_by_name(keymap, key.encode())
            sym = X.xkb_state_key_get_one_sym(state, code) if code != 0xFFFFFFFF else 0
            name = ctypes.create_string_buffer(64)
            X.xkb_keysym_get_name(sym, name, 64)
            name, char = name.value.decode(), X.xkb_keysym_to_utf32(sym)
            if name.startswith("dead_"):
                row += chr(DEAD[name[5:]]) if name[5:] in DEAD else NONE
            elif 32 < char < 0xE000 and not unicodedata.combining(chr(char)) or char == 0xA0:
                row += chr(char)
            else:
                row += NONE
        yield row


SCAN = dict(zip(KEYS, ["29"] + [f"{i:02x}" for i in range(2, 14)] + [f"{i:02x}" for i in range(0x10, 0x1C)] +
                [f"{i:02x}" for i in range(0x1E, 0x29)] + ["2b", "56"] + [f"{i:02x}" for i in range(0x2C, 0x36)] + ["7d", "73"]))
# Windows names a waiting key by the character it types with the space bar.
WAITING = {0x5E: 0x302, 0x60: 0x300, 0xB4: 0x301, 0x7E: 0x303, 0xA8: 0x308, 0xB8: 0x327, 0x2C7: 0x30C, 0x2D8: 0x306, 0xB0: 0x30A,
           0x2D9: 0x307, 0x2DD: 0x30B, 0x2DB: 0x328, 0x27: 0x301, 0x22: 0x308, 0x384: 0x301}
SPACED = {"^": "\u0302", "~": "\u0303", "`": "\u0300"}


def windows():
    found = {}
    for line in open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "layouts-windows.txt"), encoding="utf-8"):
        if line.startswith("#"):
            continue
        name, columns, *keys = line.split()
        table = {}
        for key in keys:
            scan, values = key.split(":", 1)
            for column, value in zip(columns.split(","), values.split("/")):
                text = value.rstrip("@")
                if text != "-1":
                    char = text if len(text) == 1 else chr(int(text, 16))
                    table[scan, "0167".index(column)] = chr(WAITING.get(ord(char), 0x2400)) if value.endswith("@") else char
            table.setdefault((scan, 0), NONE)
        found[name] = table
    return found


def quoted(row):
    return "".join(f"\\u{ord(c):04X}" if unicodedata.combining(c) or c == "\xa0" else "\\" + c if c in '"\\$' else c for c in row)


def compare(name, linux, table):
    """What both systems type, and what only one of them does. A character counts as covered if both have it somewhere."""
    both, only = [list(NONE * len(KEYS)) for _ in range(4)], ([], [])
    for i, key in enumerate(KEYS):
        for level in range(4):
            here = linux[level][i]
            there = table.get((SCAN[key], level), NONE)
            if (SCAN[key], 0) not in table and level < 2 and here.isalpha() and here.isascii():
                there = here  # A plain letter, which the Windows list leaves out.
            if here == there:
                both[level][i] = here
            else:
                only[0].append((level, i, there))
                only[1].append((level, i, here))
    covered = {c for row in both for c in row}
    covered |= {c for c, dead in SPACED.items() if dead in covered}
    # Only what the keys show: Linux adds many typographic signs that nobody would look for.
    wanted = lambda c: c != NONE and c not in covered and (c.isascii() or any((c == v) for v in table.values()))
    return both, [" ".join(f"{i}.{level}{c}" for level, i, c in part if wanted(c)) for part in only]


print("""// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

// Made by tools/layouts.py from xkeyboard-config (docs/licenses/xkeyboard-config.txt) and the tables of Windows (layouts-windows.txt). Do not edit by hand.

/**
 * Keyboard layouts a computer can be set to. The four rows are: alone, with Shift, with AltGr, with
 * both. Each lists the characters in the order of [Layout.KEYS]. ␀ marks a key that types nothing or
 * not the same on Windows and Linux, and an accent alone is a key that waits for the next letter.
 * What only one of the two types follows as key number, row and character.
 */
enum class Layouts(val label: String, rows: List<String>, windows: String = "", linux: String = "") {""")
tables = windows()
for name, layout, variant, label in LAYOUTS:
    both, (win, lin) = compare(name, list(rows(layout, variant)), tables[name])
    lines = ",\n".join(f'            "{quoted("".join(r))}"' for r in both)
    more = "".join(f'\n        {k} = "{quoted(v)}",' for k, v in (("windows", win), ("linux", lin)) if v)
    print(f'    {name}(\n        "{label}",\n        listOf(\n{lines},\n        ),{more}\n    ),')
print("""    ;

    val layout: Layout by lazy { Layout(name, rows, windows, linux) }
}""")
