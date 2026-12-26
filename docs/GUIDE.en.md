# Guide

[简体中文](GUIDE.md) · [Back](../README.en.md)

## Step by step

> [!WARNING]
> Don't install this on phones with Linux 4.19 or older for now. The [front page](../README.en.md) says why.

For USB you need Android 9 or later, rooted with Magisk, KernelSU or APatch, and a cable that carries data. The kernel has to play along too; the app finds that out for you. For Bluetooth alone, Android 9 or later is enough, and you can skip steps 2 and 3.

1. **Install:** there is no release yet. Open the latest successful build on the [Actions](../../../actions) page and download `plugas-debug-apk` at the bottom (GitHub asks you to sign in), or build it yourself as described on the [front page](../README.en.md#building). These packages are signed differently every time, so uninstall the old one before you install a new one.
2. **Look:** open the app and allow root. For USB, pull the cable and tap “Check USB” once. It tells you what this phone can be, and why not where it can't.
3. **Check:** connect the computer and tap “Self-check”. The phone becomes a mouse for a moment, lets go, and makes sure that its own USB comes back.
4. **Use:** pick something and plug it in. The first time is a 30-second trial: your USB comes back by itself unless you tap “Keep it”.
5. **As a second screen:** this takes Android 13 or later, root, and Wi-Fi in the computer. Tap Second screen under Media and follow the three steps on the phone.
6. **Over Bluetooth:** pick the keyboard, mouse, gamepad, scanner or knob, with Bluetooth chosen above them. The first time, tap “Let others find me” and pick this phone in the other device's Bluetooth settings. After that, one tap on the name connects. If the phone allows no ordinary Bluetooth keyboard, it changes to Low Energy: then follow the three steps on the screen and add it from the other device.

Google is starting to require registered developers in 2027, and PlugAs is not registered. If your phone refuses to install it, use `adb install`, or allow apps from unverified developers in the developer options.

## Before you use it as a security key

- The private keys are made in the phone's secure hardware and never leave it. **There is no backup.** A new phone, removing the app, a factory reset or turning off the screen lock ends them. Always keep another way to sign in for every account.
- Read the address on the phone before you give your finger. If it is wrong, tap “Not me”.
- It takes Android 11 or later and a screen lock. Phones without secure hardware are refused.
- It is not certified by FIDO, so some companies' systems won't accept it. On a rooted phone it also protects less than a hardware key you can buy; use one of those for accounts that matter most.

## What it asks permission for

- **Ads and internet:** There are no ads and no account. The app has no internet permission and sends nothing by itself.
- **Camera:** It asks for the camera only when you open the scanner or the webcam; pictures go to the computer only while a program there is looking, and are never kept.
- **Microphone:** It asks only on the sound card's page, and the microphone is open only while a program on the computer records and the app is in sight.
- **NFC and cards:** NFC answers only after you tap Start and while the app is in sight; it gives away only the lines you wrote. Cards are read only while the phone is a card reader; what they say goes straight to the computer, the phone neither looks at it nor keeps it, and bank cards are always refused.
- **Printed pages:** Printed PDFs stay in the app's own space, where no other app sees them until you open, share or save one.
- **Location:** It asks for your location only on the GPS receiver's page, tells it only to the computer at the cable, stops when you leave the page, and neither keeps it nor sends it anywhere else.
- **Bluetooth:** It asks for Bluetooth only when you pick that. It never searches for devices around you, and both sides have to agree to pair.
- **Second screen:** The second screen uses this phone's direct Wi-Fi, not the internet: phone and computer connect straight to each other, you allow each connection on the phone, and the program that receives the picture gives up root first.

## Why it is hard to lose your USB

- Your phone's own USB setup (usually called g1) is only disconnected and connected again. Nothing inside it is changed.
- Some older phones (Linux 4.19 or so) have room for one USB device only, and adding one makes them restart. PlugAs touches USB only where the kernel proves that there is room for a second one, and asks you first. Without that proof it leaves USB alone, even if you agree, and after one refusal it never tries again.
- A new device is built completely before the switch. If the switch fails, the app goes back.
- The first use of each kind of device is a 30-second trial. Writable USB drives are the exception, because pulling one halfway through a write would damage files.
- If the app exits, crashes or is killed, its helper gives USB back at once. If the helper is killed too, a watchdog takes over.
- If something else takes USB away, or the cable has been out for 10 minutes, the app tidies up by itself and tells you.
- If the computer is still writing to a drive when you unplug, the app waits until it stops, 15 seconds at most. Ejecting on the computer first is still the safe way.
- Nothing is written that survives a restart. All changes live in memory, so restarting the phone undoes them.

What protects you in each case, whether we broke it on purpose to see, and what only a real phone can prove is all in the [list of protections](PROTECTION.md) (in Chinese).

USB debugging and file transfer pause while a device is plugged in, and come back afterwards.
