# GhostESP Android

[![Build debug APK](https://github.com/shad0vvfax/ghostesp-android/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/shad0vvfax/ghostesp-android/actions/workflows/build.yml)

Android companion app for an **ESP32‑S3 running [GhostESP](https://github.com/Spooks4576/Ghost_ESP) firmware**. Connects over **USB OTG serial** and exposes GhostESP's entire console command set behind a touch‑friendly Material 3 UI with a scrolling terminal.

## Status

Early scaffold — v0.1.0. Builds, connects, sends commands and prints the device's output. The full command catalog is wired in, searchable and categorized; many commands have ready-to-send presets, and every one is editable before sending so uncommon flags remain available.

## Features

- USB OTG CDC/ACM serial (CP210x, CH34x, FTDI, Prolific, and the ESP32‑S3's native USB‑CDC).
- Baud rate 115200 by default.
- Five nav tabs — Wi-Fi, BLE, Wardrive, Portal, Shell (Shell has a segmented switch between Commands and Terminal):
  - **Wi‑Fi** — one‑tap scan → select → attack. Runs `scanap` / `scansta`, parses `list -a` / `list -s` output into rows showing SSID, BSSID, RSSI bars, channel and security. Multi‑select APs, pick one station, then tap Deauth / Handshake + Deauth / Probe flood / Auth flood / Channel switch / EAPOL logoff / Bad msg / SAE flood. The app sends `select -a <csv>` followed by the matching `attack -x` for you. `trackap` / `tracksta` chain from the current selection too.
  - **BLE** — sub-modes for **Advertisers** (`blescan -adv` / `listadv`), **AirTags** (`blescan -a` / `list -airtags`), **Detected** (`bledetect` / `bledetect -l`), and **Flippers** (`blescan -f`). Each row shows name, MAC, RSSI bars, vendor and kind tag. From Detected you can **Follow** (`bledetect -t <idx>`) or **Spoof** (`bledetect -sp <idx>`, with a confirm dialog). A **BLE spam** panel at the bottom starts Apple / MS Swift Pair / Samsung / Google Fast Pair / random cycle, with an optional custom name (≤ 20 chars) and a rename shortcut while a spam is live.
  - **Live RSSI tracking** — whenever `trackap`, `tracksta` or `bledetect -t` is running, a banner pins to the top of the matching tab showing the current dBm, a rolling sparkline (last ~240 samples, with faint guide lines at −50 / −70 / −85), and min / avg / max over the recent window. Walk toward or away from a target and watch the line move.
  - **Wardrive** — fires `wdstream start -wifi -ble -i 1000` and polls `gpsinfo -s` on a 2 s loop while active. Parses incoming lines into a GPS fix + de-duplicated observations keyed by MAC. A Canvas scatter plot shows the trail (grey polyline), observations coloured by RSSI (green strong → red weak; circles for Wi-Fi, squares for BLE), and the current fix (blue ring). Exports to a Wigle-style CSV via Android's file picker, and "Open in Maps" fires a `geo:` intent with the current fix (or the strongest observation if no fix yet).
  - **Portal** — Evil Portal manager. Pick a source: **SD file** (`listportals` → tap-to-pick), **Default** (firmware's embedded page), or **Custom HTML** (built-in editor with presets for sign-in / Wi-Fi reconnect / firmware update / blank; `Load into buffer` pushes the HTML through `evilportal -c sethtmlstr` + `[HTML/BEGIN]` / `[HTML/CLOSE]` markers). AP SSID + optional PSK fields feed `startportal`. Status header shows `Portal: live` and whether a buffered HTML is ready. Stop with the `stopportal` button.
  - **Commands** — searchable catalog across categories (Wi‑Fi, BLE, Chameleon Ultra, Communication, SD Card, LED & RGB, GPS, Evil Portal, Printer / Cast, Capture, Beacon Spam, Attacks, Network Scanners, Shell / System, Misc). Tap a command to see description, usage, presets, and an editable command line; tap **Send** to run it.
  - **Terminal** — monospace scroll‑back of everything the board prints, plus a manual command input and history.
- Auto‑open on USB attach: an intent filter launches the app when a known USB‑serial VID is plugged in.

## Build

Requires Android Studio Ladybug or newer (AGP 8.6+). First‑time project sync pulls dependencies from Maven Central and `jitpack.io` (for `usb-serial-for-android`); make sure `jitpack.io` is reachable on your build machine.

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Install with `adb install` or sideload to your phone.

GitHub Actions also builds a debug APK on every push to `main` and on manual dispatch — see the **Actions** tab, open the latest **Build debug APK** run, and download the `ghostesp-debug-apk` artifact.

## Hardware notes

- USB‑C phone with USB‑OTG host mode (most modern Android phones).
- A USB‑C to USB‑C or USB‑C to micro‑USB cable, depending on your dev board.
- On first connect Android asks whether to allow this app to access the USB device — approve.
- The ESP32‑S3's **native USB‑CDC** is already supported via the `cdc-acm` driver; the included VID list also covers common external USB‑UART bridges found on dev boards.

## Legal / ethics

Many of GhostESP's features (deauth, beacon spam, BLE spam, portals, karma, DHCP starvation, SAE flood) are illegal to use against networks or devices you do not own or have explicit permission to test. This app is a convenience interface; it does not change what the firmware will do. **Use only on your own hardware and networks, or in an authorized lab environment.**

## Roadmap
- GPS map for `blewardriving` / `startwd`.
- Wireshark PCAP streaming (`capture -wireshark`) over USB to a desktop companion.
- Optional Wi‑Fi (HTTP) transport for GhostNet AP mode.
- GPS / wardriving CSV export via Android SAF.
- BLE GhostLink bridge control.
