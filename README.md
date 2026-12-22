# GhostESP Android

Android companion app for an **ESP32‑S3 running [GhostESP](https://github.com/Spooks4576/Ghost_ESP) firmware**. Connects over **USB OTG serial** and exposes GhostESP's entire console command set behind a touch‑friendly Material 3 UI with a scrolling terminal.

## Status

Early scaffold — v0.1.0. Builds, connects, sends commands and prints the device's output. The full command catalog is wired in, searchable and categorized; many commands have ready-to-send presets, and every one is editable before sending so uncommon flags remain available.

## Features

- USB OTG CDC/ACM serial (CP210x, CH34x, FTDI, Prolific, and the ESP32‑S3's native USB‑CDC).
- Baud rate 115200 by default.
- Two tabs:
  - **Commands** — searchable list across categories (Wi‑Fi, BLE, Chameleon Ultra, Communication, SD Card, LED & RGB, GPS, Evil Portal, Printer / Cast, Capture, Beacon Spam, Attacks, Network Scanners, Shell / System, Misc). Tap a command to see description, usage, presets, and an editable command line; tap **Send** to run it.
  - **Terminal** — monospace scroll‑back of everything the board prints, plus a manual command input and history.
- Auto‑open on USB attach: an intent filter launches the app when a known USB‑serial VID is plugged in.

## Build

Requires Android Studio Ladybug or newer (AGP 8.6+). First‑time project sync pulls dependencies from Maven Central and `jitpack.io` (for `usb-serial-for-android`); make sure `jitpack.io` is reachable on your build machine.

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Install with `adb install` or sideload to your phone.

## Hardware notes

- USB‑C phone with USB‑OTG host mode (most modern Android phones).
- A USB‑C to USB‑C or USB‑C to micro‑USB cable, depending on your dev board.
- On first connect Android asks whether to allow this app to access the USB device — approve.
- The ESP32‑S3's **native USB‑CDC** is already supported via the `cdc-acm` driver; the included VID list also covers common external USB‑UART bridges found on dev boards.

## Legal / ethics

Many of GhostESP's features (deauth, beacon spam, BLE spam, portals, karma, DHCP starvation, SAE flood) are illegal to use against networks or devices you do not own or have explicit permission to test. This app is a convenience interface; it does not change what the firmware will do. **Use only on your own hardware and networks, or in an authorized lab environment.**

## Roadmap

- Parse `list -a` / `list -s` / `listadv` into structured, selectable lists, so "scan then deauth" is two taps.
- Live RSSI graphs for `trackap` / `tracksta`.
- GPS map for `blewardriving` / `startwd`.
- Wireshark PCAP streaming (`capture -wireshark`) over USB to a desktop companion.
- Optional Wi‑Fi (HTTP) transport for GhostNet AP mode.
- GPS / wardriving CSV export via Android SAF.
- BLE GhostLink bridge control.
