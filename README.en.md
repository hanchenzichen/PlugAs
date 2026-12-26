# PlugAs

**Connect your phone to a computer and it becomes a keyboard, a mouse, a USB drive and more.**

Whatever the computer is missing, the phone can be. It takes a cable or Bluetooth, and nothing to install on the computer. One tap later it is just a phone again.

[简体中文](README.md)

<p>
<img src="docs/pictures/en-home.png" width="200" alt="Start screen with a colour for each of six categories">
<img src="docs/pictures/en-mouse.png" width="200" alt="Mouse and keyboard together">
<img src="docs/pictures/en-result.png" width="200" alt="What this phone can be">
<img src="docs/pictures/en-drive.png" width="200" alt="Choosing an image to be the USB drive">
<img src="docs/pictures/en-bluetooth.png" width="200" alt="Over Bluetooth: choosing a computer, tablet or TV">
</p>
<p><img src="docs/pictures/en-board.png" width="620" alt="Turned sideways it is a full computer keyboard"></p>

> **⚠️ Don't install this on phones with Linux 4.19 or older for now.** One phone with Android 13 and Linux 4.19 kept restarting by itself after a test version was installed, and the cause is still being looked for. If you have it installed: pull the cable, uninstall PlugAs, then restart the phone once. There will be no new package until this is understood. The kernel version is in the phone's settings, under About phone.

> **This is a test version: apart from the second screen, which worked on one real phone, nothing has been tested on a real phone yet.**
> The core has only run against Linux kernels in a virtual machine, and the screens have only been drawn on a computer. That is where the pictures above come from, with sample data. Try it with a computer and files that don't matter first.

## What it is good for

- **A broken keyboard, or a comfortable sofa:** the phone is a keyboard and a touchpad. Turned sideways it is a full computer keyboard, and Fn with the space bar changes over to the mouse.
- **No USB stick at hand:** install a system from an ISO or IMG on the phone, or make an empty drive and copy files.
- **Counting stock, noting parcels:** scan a code and it is typed into the table on the computer.
- **The remote is gone:** over Bluetooth the phone is a keyboard and a touchpad for TVs, tablets and computers, without root.
- **One gamepad short:** the phone is the second one.
- **One screen short:** press Win + K on a Windows computer and the phone is a wireless second screen, without a cable and without sharing a Wi-Fi network. A Linux computer only needs the cable.
- **Broken webcam:** the phone is the camera for your meeting, front or back, over the USB cable.
- **No loudspeaker or microphone:** the phone plays the computer's sound, and its microphone records for the computer, over the USB cable.
- **A second step for signing in:** the phone is a security key. Read the address on the phone, give your fingerprint, and you are in, on websites or over SSH. By cable this takes root; where the other end has NFC, a touch does it without.
- **Handing over a card or a link:** two phones touch and it is there. The other one needs no app, and yours no root.
- **Drawing and signing:** the phone is a drawing tablet. A pen brings its pressure and lean, and a finger will do too. By cable.
- **Racing games:** the phone is a steering wheel. Turn the phone to steer, with gas and brake on the screen. In other games the gamepad can aim by moving the phone.
- **Volume and long pages:** the phone is a knob on your desk. Over Bluetooth it takes no root.
- **A computer that doesn't know where it is:** the phone is a GPS receiver for map software.
- **Keeping a page as a PDF:** the phone is a printer, and whatever the computer prints becomes a PDF on the phone. By cable.
- **A program that wants a card reader:** hold the card to the back of the phone and use your usual program. Bank cards are refused.
- **The TV remote is lost:** a phone with an infrared lamp switches the TV, changes channels and volume, without root and without connecting anything.
- **Music and debugging:** piano keys over MIDI, or a serial port for text both ways.

## Who it is for

- **A phone without root:** keyboard, mouse, gamepad, scanner and knob work over Bluetooth, and the app checks that. Where the maker left that part of Android out, Bluetooth Low Energy stands in. With NFC the phone can also be a tag with your card or a link, and a security key, by touch. With an infrared lamp it is a TV remote, and it can call out as a Bluetooth beacon.
- **A rooted phone:** connect a cable and try everything in the table below. Android decides what a phone is on USB and normal apps can't change that, so USB needs root. PlugAs uses it for this, and to tell the phone's Wi-Fi that it is a second screen. Unplugging or a restart undoes it.

There are no ads and no account. The app has no internet permission and sends nothing by itself. It asks for the camera only when you open the scanner or the webcam; pictures go to the computer only while a program there is looking, and are never kept. The same goes for the microphone: it asks only on the sound card's page, and the microphone is open only while a program on the computer records and the app is in sight. NFC answers only after you tap Start and while the app is in sight; it gives away only the lines you wrote. Cards are read only while the phone is a card reader; what they say goes straight to the computer, the phone neither looks at it nor keeps it, and bank cards are always refused. Printed PDFs stay in the app's own space, where no other app sees them until you open, share or save one. It asks for your location only on the GPS receiver's page, tells it only to the computer at the cable, stops when you leave the page, and neither keeps it nor sends it anywhere else. It asks for Bluetooth only when you pick that. It never searches for devices around you, and both sides have to agree to pair. The second screen uses this phone's direct Wi-Fi, not the internet: phone and computer connect straight to each other, you allow each connection on the phone, and the program that receives the picture gives up root first.

## Getting started

For USB you need Android 9 or later, rooted with Magisk, KernelSU or APatch, and a cable that carries data. The kernel has to play along too; the app finds that out for you. For Bluetooth alone, Android 9 or later is enough, and you can skip steps 2 and 3.

1. **Install:** there is no release yet. Open the latest successful build on the [Actions](../../actions) page and download `plugas-debug-apk` at the bottom (GitHub asks you to sign in), or build it yourself as described below. These packages are signed differently every time, so uninstall the old one before you install a new one.
2. **Look:** open the app and allow root. For USB, pull the cable and tap “Check USB” once. It tells you what this phone can be, and why not where it can't.
3. **Check:** connect the computer and tap “Self-check”. The phone becomes a mouse for a moment, lets go, and makes sure that its own USB comes back.
4. **Use:** pick something and plug it in. The first time is a 30-second trial: your USB comes back by itself unless you tap “Keep it”.
5. **As a second screen:** this takes Android 13 or later, root, and Wi-Fi in the computer. Tap Second screen under Media and follow the three steps on the phone.
6. **Over Bluetooth:** pick the keyboard, mouse, gamepad, scanner or knob, with Bluetooth chosen above them. The first time, tap “Let others find me” and pick this phone in the other device's Bluetooth settings. After that, one tap on the name connects. If the phone allows no ordinary Bluetooth keyboard, it changes to Low Energy: then follow the three steps on the screen and add it from the other device.

### Before you use it as a security key

- The private keys are made in the phone's secure hardware and never leave it. **There is no backup.** A new phone, removing the app, a factory reset or turning off the screen lock ends them. Always keep another way to sign in for every account.
- Read the address on the phone before you give your finger. If it is wrong, tap “Not me”.
- It takes Android 11 or later and a screen lock. Phones without secure hardware are refused.
- It is not certified by FIDO, so some companies' systems won't accept it. On a rooted phone it also protects less than a hardware key you can buy; use one of those for accounts that matter most.

Google is starting to require registered developers in 2027, and PlugAs is not registered. If your phone refuses to install it, use `adb install`, or allow apps from unverified developers in the developer options.

## What it can be

| Device | In the app | Bluetooth | Virtual machine | Real phone |
| --- | --- | --- | --- | --- |
| Keyboard | Live typing, a full keyboard, shortcuts, 31 layouts. Types before a system runs too; for that, leave out the serial port, MIDI, webcam and sound, or some computers won't take it | Yes | Passed; a new (UEFI) and an old (BIOS) virtual computer take it before a system runs; of 10,000 keys none was lost or stuck | Untested |
| Mouse | Touchpad gestures, a scroll lane, three buttons, media keys | Yes | Passed | Untested |
| Touchscreen | Touch the computer's screen from the phone, up to five fingers | No | Passed | Untested |
| Gamepad | Two sticks, D-pad, 12 buttons; aim by moving the phone | Yes | Passed, and SDL, which many games use, knows each button; the phone's motion sensors, Windows and Steam not tried | Untested |
| Drawing tablet | Pressure, lean, pen button, eraser, hover, undo; without a pen, a finger with a force you choose | No | Passed; a real pen and drawing programs not tried | Untested |
| Steering wheel | Turned with a finger or with the phone; gas, brake, gears, handbrake and 3 buttons; choose the angle for full lock | No | Passed, the phone's motion sensors not tried | Untested |
| Knob | Volume, scrolling, or the wheel menu that Windows has | Yes, except the wheel menu | Passed; the menu of Windows not tried | Untested |
| Scanner | QR codes, goods and parcel codes, through the camera | Yes | Typing passed; reading tested with drawn pictures only, the camera not at all | Untested |
| USB drive | A new blank drive, or your own .img or .iso, also to start a computer from | No | Passed; both virtual computers start from it and load Linux; written and ejected 100 times without a damaged byte | Untested |
| CD drive | An ISO of up to 2.2 GB; use larger ones as a USB drive | No | Passed; both virtual computers start from it and load Linux | Untested |
| MIDI | Multi-touch piano keys | No | Passed | Untested |
| Serial port | Text both ways | No | Passed | Untested |
| GPS receiver | Place, speed, course and height once a second (height needs Android 14) | No | Passed, read with an existing program; real satellites and map software not tried | Untested |
| Webcam | 720p, 1080p and 480p at up to 30 pictures a second; front or back, light, zoom, hide | No | Sending pictures passed; the phone's own camera not tried | Untested |
| Linux screen | Plug in, and a Linux computer has one more screen in its display settings, with nothing to install. Up to 1920 dots a side, without sound; a tap on the phone is a tap on the computer (off at first). The computer needs Linux 5.13 or newer | No | Passed: a test picture has the right colours in the right places, and whole pictures arrive to the dot. How smooth it is over a real cable is not measured | Untested |
| Second screen | Win + K on Windows, up to 1080p at 60 pictures a second, with sound; a tap on the phone is a tap on the computer (off at first, not tried with Windows yet), and protected videos stay black | Over Wi-Fi Direct | Not applicable; receiving from a played computer passed, delay not measured | Worked on one (Android 13, with Windows), picture and sound |
| USB network | Takes you to Android's own feature | No | Not applicable | Untested |
| Sound card | The phone plays the computer's sound, and its microphone records for the computer; each can be turned off | No | Sound passed both ways; the phone's own loudspeaker and microphone not tried | Untested |
| Security key | Signs in to websites and SSH; read the address and give your finger on the phone each time; see and delete what is kept | No; by cable or NFC | Firefox and three sign-in programs on Linux register and sign in; Windows and a real finger not tried | Untested |
| NFC tag | A touch gives a link or your card; an iPhone takes links and numbers only | Over NFC | Not applicable; read with programs that others wrote, a real touch not tried | Untested |
| Printer | What the computer prints becomes a PDF; open, share, save or delete it. Goes alone, not together with others | No | Passed: Linux prints text and pictures in colour and grey without a driver, and a document of 24 MB arrives byte for byte; Windows and Mac not tried | Untested |
| Card reader | Hold a card to the back of the phone; it only reads, and never bank cards | No | Passed with a played card; real cards and the phone's NFC not tried; Linux needs three lines first (see below) | Untested |
| Light and motion | Lends the phone's sense of light and tilt to the computer, up to ten times a second | No | Passed, the phone's own sensors not tried | Untested |
| Infrared remote | Power, channels, volume and menu for TVs: 50 sets of codes for 8 makers, try the next if one does nothing | Not needed, infrared | Not applicable; only the codes were checked, no real TV | Untested |
| Beacon | Calls out a place number or a link again and again for apps nearby; stops when you leave the page | Over Low Energy | Not applicable; only what it calls was checked, no real Bluetooth | Untested |

"Passed" means really plugged in and out on Linux kernels 5.15, 6.8 and 7.0. The computer on the other end was Linux too, not Windows. "Untested" goes away only when a person has confirmed that part on a real phone.

For Bluetooth, the virtual machine shows that a Linux computer understands what is sent: it finds the keyboard, mouse, media keys and gamepad. Android's own Bluetooth was only tried against a stand-in, so pairing and connecting still need a real phone. The same goes for Low Energy, which was tried against a played computer only. The touchscreen stays on the cable, because tests showed that Linux and Android would otherwise lose the mouse and the gamepad.

Several can be plugged in together, up to four of those for control. The printer is the exception: Linux takes over the whole device to print, and a keyboard or mouse beside it falls silent. The app is in English and Simplified Chinese and follows the phone's language.

### The card reader on Linux

Windows and Mac are documented to take any reader of this kind (not tried). Linux keeps a list of models, so this has to be added once: open `/etc/libccid_Info.plist`, and at the top of the lists `ifdVendorID`, `ifdProductID` and `ifdFriendlyName` add `<string>0x1D6B</string>`, `<string>0x0104</string>` and `<string>PlugAs Card Reader</string>`. Then restart pcscd.

## Why it is hard to lose your USB

- Your phone's own USB setup (usually called g1) is only disconnected and connected again. Nothing inside it is changed.
- Some older phones (Linux 4.19 or so) have room for one USB device only, and adding one makes them restart. PlugAs touches USB only where the kernel proves that there is room for a second one, and asks you first. Without that proof it leaves USB alone, even if you agree, and after one refusal it never tries again.
- A new device is built completely before the switch. If the switch fails, the app goes back.
- The first use of each kind of device is a 30-second trial. Writable USB drives are the exception, because pulling one halfway through a write would damage files.
- If the app exits, crashes or is killed, its helper gives USB back at once. If the helper is killed too, a watchdog takes over.
- If something else takes USB away, or the cable has been out for 10 minutes, the app tidies up by itself and tells you.
- If the computer is still writing to a drive when you unplug, the app waits until it stops, 15 seconds at most. Ejecting on the computer first is still the safe way.
- Nothing is written that survives a restart. All changes live in memory, so restarting the phone undoes them.

What protects you in each case, whether we broke it on purpose to see, and what only a real phone can prove is all in the [list of protections](docs/PROTECTION.md) (in Chinese).

USB debugging and file transfer pause while a device is plugged in, and come back afterwards.

## What it won't do

- Copy access cards, transport cards or bank cards. The card reader only passes on what a card answers; it writes nothing and breaks no protected card.
- Run attack scripts the moment it is plugged in.
- Pretend to be another brand's device, or get around a game console's restrictions.

## Building

No Android SDK, Gradle or Google server is needed. Ubuntu 24.04 is enough:

```bash
sudo apt install openjdk-21-jdk-headless maven zip unzip aapt apksigner zipalign dalvik-exchange dexdump
tools/build-apk.sh      # makes build/plugas-debug.apk; the same code, tools and key give the same file, byte by byte
tools/run-tests.sh      # unit tests
```

`lab/` holds the virtual machine tests: one machine is phone and computer at once and really plugs in every device. See the top of `lab/build-kernel.sh` and `lab/run.sh`.

## Reporting a problem

The bug icon at the top right makes a report without serial numbers, accounts or file names. Read it first, then paste it into an issue.

Before changing code, read the rules in [CLAUDE.md](CLAUDE.md). All three kinds of test must pass afterwards. [CHANGELOG.md](CHANGELOG.md) lists the changes, in Chinese.

## License and thanks

GPL-3.0, see [LICENSE](LICENSE).

The approach was learned from tejado's [USB Gadget Tool](https://github.com/tejado/android-usb-gadget) (GPL-3.0): separate gadgets through ConfigFS, reading node numbers from the kernel, and routing keyboard lights over the control pipe. The code of PlugAs is newly written. Keyboard layouts are taken from [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) ([license](docs/licenses/xkeyboard-config.txt)) and checked against the Windows tables listed on [kbdlayout.info](https://kbdlayout.info/). Remote control codes are taken from the [Flipper Zero firmware](https://github.com/flipperdevices/flipperzero-firmware) (GPL-3.0), and the menu keys of Samsung and LG from Home Assistant's [infrared-protocols](https://github.com/home-assistant-libs/infrared-protocols) (MIT). Icons come from Google's [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0).
