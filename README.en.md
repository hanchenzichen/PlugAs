# PlugAs

Turn an Android phone into a keyboard, mouse, gamepad or USB drive. Just plug it in.

[简体中文](README.md)

> **None of this code has been tested on a real phone yet.**
> The core has only run against Linux kernels in a virtual machine, and the screens have only been drawn on a computer. Try it with a computer and files that don't matter first.
> "Untested" disappears from the table below only when a person has confirmed that part on a real phone.

PlugAs checks which USB devices your phone can be, then becomes one with a tap. The other side needs no software, and one more tap brings your phone's normal USB back. It is open source, with no ads, accounts, tracking or network permission. The app itself is in Simplified Chinese for now; English is planned.

<p>
<img src="docs/pictures/home.png" width="200" alt="Home screen listing the devices this phone can be">
<img src="docs/pictures/trial.png" width="200" alt="Mouse, with the 30-second trial on first use">
<img src="docs/pictures/keyboard.png" width="200" alt="Keyboard">
<img src="docs/pictures/gamepad.png" width="200" alt="Gamepad">
</p>

These pictures were drawn on a computer with sample data. They are not screenshots from a phone.

## What it does

The app reads what your phone's kernel supports and sorts every device into four groups: ready, built into Android, still being made, and not possible on this phone, with the reason. Tap one to plug it in, or pick several at once.

| Device | In the app | Virtual machine | Real phone |
| --- | --- | --- | --- |
| Keyboard | Live typing, shortcuts, sending a whole text | Passed | Untested |
| Mouse | Touchpad gestures, media keys, slides | Passed | Untested |
| Gamepad | Two sticks, D-pad, 12 buttons | Passed | Untested |
| USB drive | A new blank drive, or your own .img or .iso | Passed | Untested |
| CD drive | An ISO of up to 2.2 GB; use larger ones as a USB drive | Passed | Untested |
| Serial port | Text both ways | Passed | Untested |
| MIDI | Multi-touch piano keys | Passed | Untested |
| USB network, webcam | Takes you to Android's own feature | Not applicable | Untested |
| Touchscreen, barcode scanner | Detection only, not usable in the app yet; the code underneath is written | Touchscreen passed, scanning tested with drawn pictures only | Untested |
| Sound card, security key, card reader, printer | Detection only, not made yet | Partly detected | Untested |

"Passed" means really plugged in and out on Linux kernels 5.15, 6.8 and 7.0. The computer on the other end was Linux too, not Windows.

## What you need

- Android 9 or later, rooted with Magisk, KernelSU or APatch
- A kernel with ConfigFS USB gadgets
- A USB cable that carries data

## Installing

There is no release yet, so you build it yourself as described below.

Google is starting to require registered developers in 2027, and PlugAs is not registered. If your phone refuses to install it, use `adb install`, or allow apps from unverified developers in the developer options.

The safest order for the first time:

1. Open the app, allow root and look at what it found.
2. Connect the phone to a computer and tap 开始体检 (start the self-check). It becomes a mouse for a moment, lets go, and checks that your phone's own USB comes back.
3. If that passes, tap a device. The first time is a 30-second trial: your USB comes back by itself unless you tap 正常，继续用 (works, keep going).

## Why it is hard to lose your USB

- Your phone's own USB setup (usually called g1) is only disconnected and connected again. Nothing inside it is changed.
- A new device is built completely before the switch. If the switch fails, the app goes back.
- The first use of each kind of device is a 30-second trial. Writable USB drives are the exception, because pulling one halfway through a write would damage files.
- If the app exits, crashes or is killed, its helper gives USB back at once. If the helper is killed too, a watchdog takes over.
- Nothing is written that survives a restart. All changes live in memory, so restarting the phone undoes them.

USB debugging and file transfer pause while a device is plugged in, and come back afterwards.

## What it won't do

- Copy access cards, transport cards or bank cards.
- Run attack scripts the moment it is plugged in.
- Pretend to be another brand's device, or get around a game console's restrictions.

## Building

No Android SDK, Gradle or Google server is needed. Ubuntu 24.04 is enough:

```bash
sudo apt install openjdk-21-jdk-headless maven zip unzip aapt apksigner zipalign dalvik-exchange dexdump
tools/build-apk.sh      # makes build/plugas-debug.apk
tools/run-tests.sh      # unit tests
```

`lab/` holds the virtual machine tests: one machine is phone and computer at once and really plugs in every device. See the top of `lab/build-kernel.sh` and `lab/run.sh`.

## Reporting a problem

The bug icon at the top right makes a report without serial numbers, accounts or file names. Read it first, then paste it into an issue.

Before changing code, read the rules in [CLAUDE.md](CLAUDE.md). All three kinds of test must pass afterwards. [CHANGELOG.md](CHANGELOG.md) lists the changes, in Chinese.

## License and thanks

GPL-3.0, see [LICENSE](LICENSE).

The approach was learned from tejado's [USB Gadget Tool](https://github.com/tejado/android-usb-gadget) (GPL-3.0): separate gadgets through ConfigFS, reading node numbers from the kernel, and routing keyboard lights over the control pipe. The code of PlugAs is newly written. Keyboard layouts are taken from [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) ([license](docs/licenses/xkeyboard-config.txt)) and checked against the Windows tables listed on [kbdlayout.info](https://kbdlayout.info/). Icons come from Google's [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0).
