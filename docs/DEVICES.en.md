# Every device: how to use it and how far it is tested

[简体中文](DEVICES.md) · [Back](../README.en.md)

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

## The card reader on Linux

Windows and Mac are documented to take any reader of this kind (not tried). Linux keeps a list of models, so this has to be added once: open `/etc/libccid_Info.plist`, and at the top of the lists `ifdVendorID`, `ifdProductID` and `ifdFriendlyName` add `<string>0x1D6B</string>`, `<string>0x0104</string>` and `<string>PlugAs Card Reader</string>`. Then restart pcscd.
