<p align="center"><img src="docs/pictures/en-banner.png" alt="PlugAs: your phone, as the device your computer is missing. Keyboard, USB drive, webcam, second screen, with nothing to install on the computer"></p>

<p align="center">
<a href="../../actions"><img src="../../actions/workflows/build.yml/badge.svg" alt="Result of the automatic build"></a>
<br><a href="README.md">简体中文</a> · <b>English</b>
</p>

# PlugAs

**Whatever the computer is missing, your Android phone can be.** Over a cable or Bluetooth it becomes a keyboard, a USB drive, a webcam, a second screen and more, over 20 devices in all. One tap later it is just a phone again.

Free and open source, without ads, accounts or internet permission.

> [!WARNING]
> **Don't install this on phones with Linux 4.19 or older for now.** One phone with Android 13 and Linux 4.19 kept restarting by itself after a test version was installed, and the cause has not been found. If you have it installed: pull the cable, uninstall PlugAs, then restart the phone once. The kernel version is in the phone's settings, under About phone.

> [!IMPORTANT]
> **This is a test version.** Only the wireless second screen has worked on a real phone, on one. Everything else has only been tried in virtual machines or against stand-ins. Start with a phone, a computer and files that don't matter.

## What it can be

| | |
| --- | --- |
| 🔵 **Control** | Keyboard, mouse, touchscreen, gamepad, scanner, drawing tablet, steering wheel, knob, TV remote |
| 🟠 **Storage** | USB drive and CD drive (a computer can be installed from both), NFC card or link |
| 🔴 **Media** | Webcam, wireless second screen for Windows, second screen by cable for Linux, speaker and microphone |
| 🟣 **Music** | MIDI keys |
| 🟢 **Develop** | Serial port, GPS receiver, printer (makes PDFs), light and motion sensors, Bluetooth beacon, USB network |
| 🟡 **Security** | Security key for signing in, card reader (never bank cards) |

How each one works and how far it is tested: [all devices](docs/DEVICES.en.md).

<p align="center">
<img src="docs/pictures/en-screen.png" width="24%" alt="Wireless second screen: three steps, and Win + K on the computer connects">
<img src="docs/pictures/en-drive.png" width="24%" alt="An image on the phone as a USB drive">
<img src="docs/pictures/en-gamepad.png" width="24%" alt="Gamepad with two sticks, D-pad and 12 buttons">
<img src="docs/pictures/en-bluetooth.png" width="24%" alt="Over Bluetooth: choosing a computer, tablet or TV">
</p>
<p align="center"><img src="docs/pictures/en-board.png" width="97%" alt="Turned sideways, the phone is a full computer keyboard"></p>

<sub>These are the app's screens, drawn on a computer with sample data.</sub>

## Will it work on my phone?

Android 9 or later for all of it.

| Your phone | What works |
| --- | --- |
| **Not rooted** | Over Bluetooth: keyboard, mouse, gamepad, scanner, knob. Without connecting anything: NFC card and security key (needs NFC), TV remote (needs an infrared lamp), Bluetooth beacon |
| **Rooted** | All of that, and every device on the cable. The phone's kernel has to play along too; the app finds out, and says why where it can't |
| **Rooted, Android 13 or later** | The wireless second screen for Windows as well |

Why the cable needs root: Android decides what a phone is on USB, and normal apps can't change that.

## Getting started

There is no release yet. To try it now:

1. **Install:** open the latest successful build on the [Actions](../../actions) page and download `plugas-debug-apk` at the bottom (GitHub asks you to sign in), or [build](#building) it yourself.
2. **Look:** open the app to see what this phone can be. For the cable, tap “Check USB” once first.
3. **Use:** pick something and plug it in. The first time is a 30-second trial: your USB comes back by itself unless you tap “Keep it”.

The second screen, Bluetooth and the security key have a few steps of their own: see the [guide](docs/GUIDE.en.md).

## How far it is tested

| Where | Result |
| --- | --- |
| **Real phones** | One only, Android 13 with Linux 4.19, with early test versions. As a wireless second screen for Windows it worked, picture and sound. Devices on the cable could not be used, Bluetooth did not start, and the phone kept restarting. Later versions have not been on a real phone |
| **Virtual machines** | Linux 5.15, 6.8 and 7.0. The devices on the cable pass on all three; also tried: starting a computer from the phone, 10,000 keys, 100 ejects of a drive, 20 times in and out |
| **Not tried** | Mac; Windows with anything but the wireless second screen; real Bluetooth connections, NFC, infrared, cameras and sensors |

## Can it break my phone's USB?

- **Your phone's own setup is not changed.** It is disconnected, and connected again afterwards.
- **No proof, no touch.** Unless the kernel proves that it has room for a new device, USB is left alone, even if you agree.
- **Mistakes undo themselves.** If the app crashes, is closed, or a switch fails, its helper gives USB back to the phone.
- **A restart undoes everything.** Nothing is written that survives one.

Whatever can be broken in a virtual machine was broken on purpose to see; each case is in the [list of protections](docs/PROTECTION.md) (in Chinese). Permissions are explained in the [guide](docs/GUIDE.en.md#what-it-asks-permission-for).

## What it won't do

It doesn't copy access cards, transport cards or bank cards, runs no attack scripts when plugged in, doesn't pose as another brand's device, and doesn't get around a game console's restrictions.

## Building

No Android SDK or Gradle is needed. Ubuntu 24.04 is enough:

```bash
sudo apt install openjdk-21-jdk-headless maven zip unzip aapt apksigner zipalign dalvik-exchange dexdump
tools/build-apk.sh      # makes build/plugas-debug.apk
tools/run-tests.sh      # unit tests
```

The same code, tools and key give the same file, byte by byte. `lab/` holds the virtual machine tests, which really plug in every device; see the top of `lab/run.sh`.

## Problems and changes

- **Something is wrong:** the bug icon at the top right of the app makes a report without serial numbers, accounts or file names. Read it first, then paste it into an [issue](../../issues).
- **Changing the code:** read the rules in [CLAUDE.md](CLAUDE.md) first.
- **What changed:** see the [changelog](CHANGELOG.md) (in Chinese).

## License and thanks

GPL-3.0, see [LICENSE](LICENSE).

The approach was learned from tejado's [USB Gadget Tool](https://github.com/tejado/android-usb-gadget) (GPL-3.0): separate gadgets through ConfigFS, reading node numbers from the kernel, and routing keyboard lights over the control pipe. The code of PlugAs is newly written. Keyboard layouts are taken from [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) ([license](docs/licenses/xkeyboard-config.txt)) and checked against the Windows tables listed on [kbdlayout.info](https://kbdlayout.info/). Remote control codes are taken from the [Flipper Zero firmware](https://github.com/flipperdevices/flipperzero-firmware) (GPL-3.0), and the menu keys of Samsung and LG from Home Assistant's [infrared-protocols](https://github.com/home-assistant-libs/infrared-protocols) (MIT). Icons come from Google's [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0).
