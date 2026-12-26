# PlugAs: notes for whoever works on the code

An Android app (Kotlin, framework views only, no libraries) that lets a phone pose as other devices: over USB with root, over Bluetooth without.

## Layout
- `core/`: plain Kotlin without Android. Detection, ConfigFS, HID reports, disk images, and the root helper with its protocol.
- `Layouts.kt` is made by `tools/layouts.py`; change `tools/layouts-windows.txt` or the script, never the file. The app keeps the chosen one in `Store.layout`.
- `core/Room.kt`: whether this phone has room for a gadget of ours at all. Read it before touching `Scanner` or `GadgetController`.
- `core/scan/`: reads QR and bar codes from a grey picture. `ui/ScannerPanel.kt` feeds it from the camera.
- The sound card: `native/plugsnd.c` moves sound between the kernel's sound card and pipes, `core/Sound.kt` lays out the gadget and makes up for clocks that differ, `RootHelper.Sound` runs the program, `SoundBox.kt` is the phone's loudspeaker and microphone, `ui/SoundPanel.kt` the screen.
- `native/plughid.c` leaves answers with newer kernels for a computer that asks for a report (`HidDescriptors.answers`); older ones have no such way. `LAB_PART=ask` tries it.
- The webcam: `native/plugcam.c` (a small program without a C library, built by `tools/build-native.sh`, packed as `libplugcam.so`) answers the computer and hands pictures to the kernel. `core/Webcam.kt` lays out the gadget and turns pictures, `RootHelper.Camera` runs the program, `Feed.kt` makes JPEGs or the "camera off" card, `ui/Lens.kt` is the phone's camera for both panels.
- `app/`: the Android part. `Engine` is the only state holder; `ui/Texts.kt` holds every word shown, Chinese and English side by side.
- `Link.kt`: the interface between the screens and a connection. `UsbLink` (root helper) and `BluetoothLink` (Android's `BluetoothHidDevice`) implement it; `Engine.way` says which one is in use. Panels send the bytes of a USB device whatever the way.
- `core/Wireless.kt`: the one descriptor for Bluetooth, the translation of USB reports, and the `Outbox` that joins waiting movements.
- `ui/Theme.kt`: colours (`Tone` per category, `Palette.plain` for lists, `Palette.full` for a device in use) and the building blocks (`Kit`). A state is never shown by colour alone.
- `ui/Panels.kt`: the controls of each device. A panel lets go of everything in `release` and rearranges itself in `onResize`.
- The security key: `core/key/` is all of it without Android. `Ctap` is what the messages mean, `KeyHid` and `KeyNfc` carry them over USB and NFC, `KeyOwner` is the user and the key store. `KeySafe.kt` is the owner on Android, `ui/KeyPanel.kt` asks. The root helper only passes packets on.
- NFC: `core/nfc/Tag.kt` is a read-only tag and what goes into it, `TouchLink.kt` the way and the two services, `ui/TagScreen.kt` what the user writes.
- `README.md` and `README.en.md` say the same, and so do `docs/DEVICES.md` (every device and how far it is tested) and `docs/GUIDE.md` (steps, permissions) with their `.en.md`. Change both languages, and claim only what was tested. The front page stays short; details go into those two. Its pictures are drawn from the UI tests, `docs/pictures`.
- `lab/`: tests against a real kernel in QEMU with `dummy_hcd`. `tools/`: build without Gradle or the Android SDK.

- Devices for which the kernel has no driver (`core/Pipes.kt`, FunctionFS): the printer, the card reader, light and motion. The helper only moves bytes (`RootHelper.Pipes`); everything that understands them runs in the app: `core/print/` with `PrintTray` and `ui/PrintPanel.kt`, `core/nfc/CardReader.kt` with `CardDesk` and `ui/CardPanel.kt`, `core/Senses.kt` with `SenseFeed` and `ui/SensePanel.kt`. A new connection is always announced to the app, and nothing of the last one may leak into it. Nobody may ever wait by reading the control file `ep0`: the read keeps a kernel lock that taking the device away needs, and USB hangs. `native/plugwait.c` waits instead.
- `ui/AloneScreens.kt`: what the phone does with nothing plugged in, the infrared remote (`core/Infrared.kt`) and the beacon (`core/Beacon.kt`).

- The screen on the cable: `core/screen/UsbDisplay.kt` speaks the kernel's protocol for USB screens (`include/drm/gud.h`, driver `gud`). `Gud` is the half that the root helper uses: fixed answers, and how many bytes follow an order, so that `RootHelper.Pipes` can read more than a packet at once. An order must never overtake the bytes before it. `DisplayPainter.kt` draws, `ui/DisplayPanel.kt` is the screen; `PicturePanel` is what it shares with the wireless one.
- The second screen: `native/plugscreen.c` holds the wire to the one computer after giving up root, and a second copy of it the way back for fingers (`TouchBack.kt`, off unless the user turns it on before connecting); `core/screen/` is everything behind it (`ScreenHost` in the helper; `ScreenSession`, `WfdSink`, `StreamReader` in the app). `WfdGate.kt` is a process of its own that tells Android's Wi-Fi about the screen and puts it back, started a second time through `native/plugshell.c` as the user of adb. `ScreenLink.kt` is Wi-Fi Direct, `ScreenPlayer.kt` the decoder, `core/screen/Edid.kt` what an upright screen says about itself (check it with `edid-decode -c`), `ui/ScreenPanel.kt` the screen.

- More input: `ui/InputPanels.kt` (drawing tablet, wheel, knob), `ui/Motion.kt` with `core/Tilt.kt` (what moving the phone means), `ui/GpsPanel.kt` with `core/Nmea.kt`.
- `LowEnergyDevice.kt` with the table in `core/LowEnergy.kt`: a keyboard over Bluetooth Low Energy, which `BluetoothLink` falls back to when the ordinary way is refused. It sends to nobody who has not used an encrypted entry since connecting.

## How it works
The app starts `core/HelperMain` as root with `su -c ... app_process` from its own APK and talks to it over stdin and stdout.
The helper builds a gadget named `plugas`, disconnects the phone's gadget from the controller, connects ours, and passes data to the device nodes.

## Rules that keep phones safe
1. Never create, change or delete anything inside the phone's own gadget. Only write its `UDC` file.
2. Build our gadget completely before switching. On any error go back and say so.
3. Before deleting a function, disconnect and close its device node. Old kernels crash otherwise (CVE-2022-50568).
4. No shell lines made from data. `HelperMain.command` is the only one, and it quotes.
5. Only regular `.img` and `.iso` files in shared storage may become a disk.
6. Dropped input must end with a "nothing pressed" report.
16. A ConfigFS attribute gets one write, never a loop: some say they took less than they did.
17. The microphone is open only while a program on the computer records, the user left it on, and the app is in sight.
18. A private key is made in secure hardware, needs a finger or the screen lock for every single use, and is never backed up, copied or replaced by one in software. The screen shows the address the browser named, never a name a website chose. No computer may delete or list keys. No site and no account goes into the log or the report.
19. The two NFC services are off unless the user started one, and answer nothing while the app is out of sight. Only what the user typed is given away. Cards are read only while the phone is a card reader and in sight, for the computer alone, and never copied.
7. Change nothing of the phone's that survives a restart. What the app keeps for itself, such as the journal and the list of sign-ins, stays in its own folder.
8. Tools started as root get a time limit, and USB is only switched while holding `RootHelper.switching`.
9. Everything is untested on real phones until a person confirms it. Keep the notices in the README, `docs/DEVICES.md`, the release notes and the app; remove one only for a confirmed part.

15. Never create a gadget on a phone unless `Kernel.roomForSecond` proves that there is room and the user has agreed; can't tell means don't touch, and the user's yes doesn't replace the proof. Never again after a refusal: kernels before Android counted its gadgets keep a broken pointer after a refusal and crash at the next cable. This happened on a real phone (Linux 4.19), twice: 0.5.1 asked where it couldn't tell.

10. The Bluetooth descriptor never changes for a paired device: the other end remembers it. A change means everyone has to pair again, so say so in the release notes.
11. Never search for Bluetooth devices and never confirm a pairing. No Bluetooth address or name goes into the diagnostic report.

12. Every way in which something can go wrong has a line in `docs/PROTECTION.md`: what protects the user, and how that was tried. A new device or connection adds its lines there and, where a virtual machine can break it, a check in `lab/ProtectionLab.kt`.
13. Few words on the screens. What an icon, a place or a colour already says is not written; long explanations open with a tap. The untested notice, why root is needed, the trial, ejecting a drive, and reasons with the next step always stay.

14. Nothing that runs as root reads what comes over the air. The second screen listens only on Wi-Fi Direct, only to the computer that the user allowed for this one connection, and only while its page is open. No key, address or name of a computer goes into the log. The app never gets the internet permission.

## Proven, documented only, needs a phone
- Proven in the lab (kernels 5.15, 6.8 and 7.0): detection, switching and going back, the 30-second trial, the self-check, keyboard, mouse, gamepad, disk, CD, serial, MIDI, crash recovery.
- Proven in the lab too: touch screen, scanner as a keyboard, delay measurement, 24 of the 31 keyboard layouts (typed on a Linux console; needs `apt install kbd console-data`). `DeviceKind.pluggable` lists what the helper can plug in, `Stage.BUILT_IN` what the app offers.
- Proven with drawn pictures only: `core/scan`. Run `lab/scan-pictures.py` and `lab/scan.sh` after changing it; a misread counts as a failure, a miss does not.
- Proven in the lab too: what a Linux computer makes of the Bluetooth reports (through uhid). A touch screen in the same descriptor makes Linux drop the mouse and the gamepad, so it stays on USB.
- Tried only against a stand-in for Android's service: `BluetoothLink` (registering, calling, sending, losing the connection, letting go).
- Proven in the lab too (`LAB_PART=camera`, joined over usbip with `lab/vudc-video.patch`): pictures reach a Linux computer unchanged.
- Proven in the lab too (`LAB_PART=sound`): sound arrives unchanged both ways, with either kind of sound card the kernel offers, alone and beside a keyboard, serial port and MIDI. Not Windows, not the phone's own loudspeaker and microphone (`SoundBox.kt` ran against stand-ins).
- Proven with `lab/screen.sh`: the second screen from the root helper on, against a played computer in a network namespace. Not Windows.
- Proven in the lab too (`LAB_PART=key`): libfido2, OpenSSH and python-fido2 on a Linux computer register and sign in over USB; refusing, cancelling, pulling the plug and noise. A website in Firefox too, with `LAB_BROWSER=<firefox>`. Not Windows. `lab/nfc.sh` does the same over NFC without the radio, and has nfcpy read the tag.
- Tried only against stand-ins: Android's key store, the question for a finger and the NFC services (`KeySafe.kt`, `TouchLink.kt`).
- Worked on one real phone (Android 13, Linux 4.19) with a Windows computer: the second screen, picture and sound, with `WfdGate` as root. Delay not measured. On the same phone `registerApp` answers false and the "registered" callback comes later, so the answer is never trusted (0.5.2, not tried on the phone yet).
- Proven in the lab too (`LAB_PART=room`, kernel with `lab/one-gadget.patch`): the crash of phones that hold one gadget, and that nothing of ours leads to it.
- Proven in the lab too (`LAB_PART=input`): drawing tablet, wheel, knob, GPS receiver. Pens, motion sensors, satellites and `LowEnergyDevice` were tried only against stand-ins.
- Proven in the lab too (`LAB_PART=print`, needs `apt install cups cups-client cups-filters cups-ipp-utils ipp-usb poppler-utils` and CONFIG_INET_DIAG; `LAB_PART=card`, needs `pcscd libccid python3-pyscard opensc` and the HID sensor drivers): the printer against ipp-usb, CUPS and the test for driverless printers; the card reader against pcscd with played cards; light and motion through Linux's own drivers.
- Proven in the lab too (`lab/boot.sh`, `LAB_PART=long`, `LAB_PART=hour`): another virtual computer, with old and with new firmware, starts from the phone and takes its keyboard before a system runs; ten thousand keys, a hundred ejects, an hour of microphone. The device class 0xEF is only for functions with several interfaces: firmware compares it and then finds no keyboard.
- Proven in the lab too (`LAB_PART=display`, needs `libdrm-tests weston seatd` and a kernel with DRM_GUD): the screen on the cable against Linux's own driver, with touch beside it.
- Tried only against a stand-in: the infrared lamp, the beacon, `CardDesk` (the phone's NFC reader), `SenseFeed`.
- Tried only against a stand-in: `ui/Lens.kt`, the phone's camera itself.
- From documentation only: Android's `svc usb` fallback, HID slot limit on vendor kernels, the settings pages for tethering and Android's own webcam.
- Needs a phone: `app_process` under each root manager, SELinux, vendor USB services, FIFO limits, ADB and MTP coming back, the dex made by `dx`.

## Before handing over
Run `tools/build-apk.sh`, `tools/run-tests.sh` and `lab/run.sh` with an old and a new kernel (also with `LAB_PART=camera`, `LAB_PART=sound`, `LAB_PART=key`, `LAB_PART=ask` and `LAB_PART=input`, which the full run leaves out, and `lab/nfc.sh`; `LAB_PART=wireless` for Bluetooth alone, `LAB_PART=print`, `LAB_PART=card` and `LAB_PART=display` for the devices that go through FunctionFS, `LAB_PART=long` and `lab/boot.sh` for endurance and starting a computer, `LAB_PART=protection` for what `docs/PROTECTION.md` lists, `LAB_PART=room` for phones that hold one gadget only) and `lab/screen.sh`, review the whole code, and add to `docs/REVIEWS.md` what was found and fixed.
Bump `version.properties` for every APK given to someone, or Android refuses the update.
After a push, wait for the build on GitHub to end and only then hand over the APK.
The build uses `dx`, so the standard library stays at 1.9.25; the script stops if a call needs a newer Android or a newer dex tool.
