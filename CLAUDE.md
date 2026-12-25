# PlugAs: notes for whoever works on the code

An Android app (Kotlin, framework views only, no libraries) that lets a rooted phone pose as other USB devices.

## Layout
- `core/`: plain Kotlin without Android. Detection, ConfigFS, HID reports, disk images, and the root helper with its protocol.
- `Layouts.kt` is made by `tools/layouts.py`; change `tools/layouts-windows.txt` or the script, never the file. The app keeps the chosen one in `Store.layout`.
- `core/scan/`: reads QR and bar codes from a grey picture. `ui/ScannerPanel.kt` feeds it from the camera.
- `app/`: the Android part. `Engine` is the only state holder; `ui/Texts.kt` holds every word shown, Chinese and English side by side.
- `ui/Theme.kt`: colours (`Tone` per category, `Palette.plain` for lists, `Palette.full` for a device in use) and the building blocks (`Kit`). A state is never shown by colour alone.
- `ui/Panels.kt`: the controls of each device. A panel lets go of everything in `release` and rearranges itself in `onResize`.
- `README.md` and `README.en.md` say the same; change both, and claim only what was tested.
- `lab/`: tests against a real kernel in QEMU with `dummy_hcd`. `tools/`: build without Gradle or the Android SDK.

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
7. Write nothing that survives a restart, except the journal in the app's own folder.
8. Tools started as root get a time limit, and USB is only switched while holding `RootHelper.switching`.
9. Everything is untested on real phones until a person confirms it. Keep the notices in the README, the release notes and the app; remove one only for a confirmed part.

## Proven, documented only, needs a phone
- Proven in the lab (kernels 5.15, 6.8 and 7.0): detection, switching and going back, the 30-second trial, the self-check, keyboard, mouse, gamepad, disk, CD, serial, MIDI, crash recovery.
- Proven in the lab too: touch screen, scanner as a keyboard, delay measurement, 24 of the 31 keyboard layouts (typed on a Linux console; needs `apt install kbd console-data`). `DeviceKind.pluggable` lists what the helper can plug in, `Stage.BUILT_IN` what the app offers.
- Proven with drawn pictures only: `core/scan`. Run `lab/scan-pictures.py` and `lab/scan.sh` after changing it; a misread counts as a failure, a miss does not.
- Only compiled: the camera in `ui/ScannerPanel.kt`.
- From documentation only: Android's `svc usb` fallback, HID slot limit on vendor kernels, webcam and tethering screens.
- Needs a phone: `app_process` under each root manager, SELinux, vendor USB services, FIFO limits, ADB and MTP coming back, the dex made by `dx`.

## Before handing over
Run `tools/build-apk.sh`, `tools/run-tests.sh` and `lab/run.sh` (on an old and a new kernel), review the whole code, and add to `docs/REVIEWS.md` what was found and fixed.
Bump `version.properties` for every APK given to someone, or Android refuses the update.
The build uses `dx`, so the standard library stays at 1.9.25; the script stops if a call needs a newer Android or a newer dex tool.
