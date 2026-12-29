<p align="center"><img src="docs/logo.png" width="150" alt="LFMouse logo: a phone showing a mouse made of metal and rope"></p>
<h1 align="center">LFMouse – use your Android phone as a real mouse</h1>
<p align="center">Lay the phone on the table and slide it. The front camera tracks the ceiling.<br>Works over Bluetooth, no software needed on the computer.</p>

LFMouse ("looking for mouse") turns an Android phone into a computer mouse that you move across the table. It is not a touchpad app and not an air mouse: the selfie camera looks at the ceiling and measures how far the phone has moved.

**Why it exists:** I wanted to play World of Warcraft on my MacBook and had no mouse with me. Playing on the trackpad was not fun. The goal was to build something from my phone that plays better than the trackpad. For me, it does.

<p align="center">
<img src="docs/screenshots/main.png" width="23%" alt="Main screen with left and right mouse button, wheel and precise button">
<img src="docs/screenshots/numpad.png" width="23%" alt="Numpad for the computer on the phone">
<img src="docs/screenshots/settings.png" width="23%" alt="Settings with places and pointer speed">
<img src="docs/screenshots/tutorial.png" width="23%" alt="Tutorial page: placing the phone">
</p>

## Features

- Move the pointer by sliding the phone, like a mouse
- Left and right button, scroll wheel (tap for middle click, hold to keep it pressed), volume keys as mouse buttons
- Lift the phone to reposition it, the pointer waits
- Precise button for small targets, pointer acceleration
- 8 assignable keys and a numpad, useful for games
- Places: calibration and speed per location, e.g. desk and sofa
- Bluetooth mouse and keyboard (HID), or USB cable on a Mac
- English and German, built-in tutorial
- No ads, no account, no internet connection needed. Camera images are processed on the phone and not saved.

## Install

1. Download `LFMouse.apk` from the [latest release](https://github.com/AlbertZweistein-2/LFMouse/releases/latest) on your phone and open it.
2. Allow the installation. On Samsung phones you may have to turn off *Auto Blocker* during the installation.
3. Follow the tutorial: pair the phone with your computer, then calibrate (45 seconds).

Requirements: Android 12 or newer, a front camera, a gyroscope, and a phone that allows Bluetooth HID.

## Will it work for me?

| | |
|---|---|
| Tested phone | Samsung Galaxy S24. Other phones are untested, please [report](https://github.com/AlbertZweistein-2/LFMouse/issues) how it goes. |
| Tested computer | MacBook with macOS. Over Bluetooth the phone acts as a standard mouse, so Windows and Linux should work, but this is untested. |
| Good conditions | Steady light, a ceiling with a lamp, edges or corners |
| Bad conditions | Plain white ceiling, dark room, flickering light from a TV |
| Known weakness | Ceilings with long parallel beams: motion along the beams is less accurate. If the ceiling has almost no structure in one direction, the pointer can drift that way while you move. |

A real mouse is still better. LFMouse is for the days when you do not have one.

## How it works

<p align="center"><img src="docs/how-it-works.svg" width="760" alt="Diagram: the phone lies on the table, the front camera sees the ceiling, gyroscope and accelerometer support it"></p>

Phone mice that only use motion sensors have to integrate acceleration twice, so small errors grow and the pointer drifts. LFMouse uses the ceiling as a fixed reference instead:

1. **Image tracking.** Each camera image is reduced to 120×160 grey pixels. The shift against a reference image is estimated with a robust Lucas-Kanade method over 48 tiles, solved jointly so that straight edges do not mislead it.
2. **Gyroscope.** Tilting by 1° looks like sliding by about 3 cm. The gyroscope removes tilting and provides the rotation.
3. **Accelerometer.** It bridges the camera delay, rejects image errors and detects when the phone is lifted.
4. **Rest lock.** If both sensors report rest, the pointer does not move, even if the light changes.

Measured on a Galaxy S24: 60 images and 250 sensor values per second, 7–10 ms computing time per image. A camera image is about 45–70 ms old when it arrives; the sensors predict the motion in between.

## Cable mode (macOS)

Bluetooth is the easy way. The cable avoids radio problems but needs USB debugging and `adb`:

```sh
python3 server.py
```

Then choose *Cable* in the app. Allow your terminal under *System Settings > Privacy & Security > Accessibility*.

## Build from source

No Gradle and no dependencies. You need a JDK 17+ and the Android SDK (`platforms;android-35`, `build-tools;35.0.0`).

```sh
ANDROID_HOME=/path/to/sdk app/build.sh install
```

| File | Purpose |
|---|---|
| `Flow` | motion from the camera image |
| `Fusion`, `Inertia` | sensors, rest lock, prediction, lifting, acceleration |
| `Calibration` | adapts to phone, case and ceiling height |
| `Bluetooth`, `Link` | connection to the computer |
| `Pad`, `Settings`, `Tutorial` | user interface |

`app/test/SyntheticCeiling.java` checks the tracking with simulated ceilings and runs on any computer:

```sh
cd app && javac -d build/test src/io/github/albertzweistein2/lfmouse/Flow.java test/SyntheticCeiling.java
java -cp build/test io.github.albertzweistein2.lfmouse.SyntheticCeiling
```

## FAQ

### Can I use my phone as a mouse without installing anything on the computer?

Yes. In Bluetooth mode the computer sees a normal Bluetooth mouse and keyboard.

### Does it work without Wi-Fi?

Yes. It uses Bluetooth or a USB cable.

### Can I play games with it?

It was made for World of Warcraft, including turning the camera with the right button held. For fast shooters it is not precise enough.

### Is there an iPhone version?

No.

### Are camera images stored or sent?

No. There is one exception for developers: *Settings > Advanced* can record 60 seconds of tiny grey images on the phone. This only happens if you start it, and the recording stays on the phone.

### Why does the app ask for the internet permission?

Android requires it for the cable mode, which talks to `server.py` through a local connection (127.0.0.1). The app does not connect to any server on the internet.

### The pointer jitters or creeps. What can I do?

Turn on a steady lamp, calibrate again, and keep your fingers away from the front camera. Avoid flickering light.

## License

LFMouse is source-available, not open source in the OSI sense. It is licensed under the [PolyForm Noncommercial License 1.0.0](LICENSE.md) with an [additional permission](ADDITIONAL-PERMISSION.md):

- Allowed: private use, changing and sharing it noncommercially, and using the app as your mouse at work
- Not allowed: selling it or building products or services from it

## Credits

[SmartMouse](https://github.com/VirtCode/SmartMouse) by VirtCode was the starting point for the idea. LFMouse shares no code with it.

World of Warcraft is a trademark of Blizzard Entertainment. This project is not affiliated with or endorsed by Blizzard.
