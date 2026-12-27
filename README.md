# GhostESP Android

[![Build debug APK](https://github.com/shad0vvfax/ghostesp-android/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/shad0vvfax/ghostesp-android/actions/workflows/build.yml)

Android companion app for an **ESP32‑S3 / C5 / C6 running [GhostESP](https://github.com/shad0vvfax/ghostesp) firmware** (fork of [Spooks4576/Ghost_ESP](https://github.com/Spooks4576/Ghost_ESP) built for the Lonely Binary S3 Gold). Connects over **USB OTG serial** and exposes GhostESP's entire console command set behind a touch‑friendly Material 3 UI with a scrolling terminal, live detectors, BadUSB controls and wardrive mapping.

## Features

### Connection

- **USB‑OTG serial** with a three‑tier driver resolver — default `usb-serial-for-android` probe table, custom overlay for modern WCH CH34x PIDs (0x55D3..0x55DB) and SiLabs CP21xx revisions, then a `CdcAcmSerialDriver.probe()` rescue for anything enumerating as generic USB‑CDC class 2/2. Covers CP210x, CH340 / CH341 / CH343 / CH9102F, FTDI, Prolific, and the ESP32‑S3/C3/C5/C6 **native USB‑CDC‑JTAG** (VID 0x303A).
- Auto‑open on USB attach — the manifest filter covers every bridge VID above plus a CDC‑ACM catch‑all so unknown-revision bridges still route to the app.
- **Baud‑rate picker** in the Terminal header (9600, 19200, 38400, 57600, 74880, 115200, 230400, 460800, 921600, 1500000). Changes re‑apply to the open port live — no reconnect needed.
- **Status subtitle in the top bar** turns red on Disconnected / Error, and shows the detected chip (ESP32‑S3 / C5 / C6) + USB product name once connected. No per‑tab banners.

### Five bottom‑nav tabs

- **Wi‑Fi** — sub‑modes for **Access points**, **Stations**, and **Detectors**.
  - Scan → multi‑select → attack flow. `scanap` / `scansta` / `list -a` / `list -s` parse into rows with SSID, BSSID, RSSI bars, channel, security, and a **2.4 / 5 GHz band badge**. When a dual‑band chip (C5/C6) returns any 5 GHz APs, filter chips (All / 2.4 / 5) appear above the list with live counts; hidden on 2.4‑only scans to keep the S3 view uncluttered.
  - Attack chips run Deauth / Handshake + Deauth / Channel switch / EAPOL logoff / Probe flood / Bad msg / Auth flood / SAE flood (sends `select -a <csv>` + `attack -x` for you). A prominent **Stop all attacks** chip (error‑container styled) kills every wifi‑attack family at once via `stopdeauth`.
  - `trackap` / `tracksta` chain from the current selection.
  - **Detectors** sub‑mode: live `flockscan` and `pineap` parsing with per‑device rows and signal history.
- **BLE** — sub‑modes for **Advertisers** (`blescan -adv` / `listadv`), **AirTags** (`blescan -a` / `list -airtags`), **Detected** (`bledetect` / `bledetect -l`), **Flippers** (`blescan -f`). Each row shows name, MAC, RSSI bars, vendor and kind tag. From Detected: **Follow** (`bledetect -t`) or **Spoof** (`bledetect -sp`, with confirm dialog). **BLE spam** panel starts Apple / MS Swift Pair / Samsung / Google Fast Pair / random cycle with an optional custom name (≤ 20 chars) and inline rename while live; always‑visible **Stop spam** destructive chip ends it.
- **Wardrive** — `wdstream start -wifi -ble -i 1000` with a `gpsinfo -s` poll every 2 s. Parses lines into a GPS fix + de‑duplicated observations keyed by MAC. **Collapsible Canvas map** (Small 180 dp / Big 380 dp / Hidden cycle) — trail polyline, observations colored green→red by RSSI (circles Wi‑Fi, squares BLE), current fix as a blue ring. **Export CSV** via SAF (Wigle format). **Open in Maps** fires a `geo:` intent with the current fix or the strongest observation.
- **Portal** — Evil Portal manager with pickable source: **SD file** (`listportals`), **Default** (embedded), or **Custom HTML** (editor with presets for sign‑in / Wi‑Fi reconnect / firmware update / blank; `Load into buffer` streams through `evilportal -c sethtmlstr` + `[HTML/BEGIN]/[HTML/CLOSE]` markers). AP SSID + optional PSK feed `startportal`. **Start portal** / **Stop** live above the divider; a **Karma lure** card below spams every listed SSID so a victim auto‑joins and the card auto‑launches the captive portal for whichever SSID it spoofed. "Seed from probes" fills the SSID list by listening for probe requests via `listenprobes`.
- **Shell** — three sub‑tabs plus a **Flash** button in the header.
  - **Cmds** — searchable catalog across 16 categories (Wi‑Fi, BLE, Chameleon Ultra, Communication, SD Card, LED & RGB, GPS, Evil Portal, Printer / Cast, Capture, Beacon Spam, Attacks, Network Scanners, **BadUSB (HID)**, Shell / System, Misc). Tap a command for description, usage, presets, editable command line; sending auto‑jumps to Terminal.
  - **Terminal** — monospace scroll‑back of everything the board prints, baud‑rate picker, **Export** (SAF), **Clear**, selectable text per line (`SelectionContainer`), sticky‑bottom scroll, high‑rate log coalescing (16 ms publisher + stable `LogEntry` ids) so ingest stays smooth past the 2000‑line cap.
  - **BadUSB** — companion for the firmware's `badusb` command family (CONFIG_HAS_BADUSB=y, S3 only). Cards for:
    - **DuckyScripts on SD** — Refresh pulls `badusb list` from `/mnt/ghostesp/badusb/`, per‑row Run, Run builtin, Stop.
    - **Type text** — ad‑hoc `badusb type` keystrokes.
    - **Mouse jiggler** — single Switch for `jiggle_start/stop`.
    - **Trackpad (HID mouse)** — enable toggle, drag surface via `pointerInput` → `trackpad_move` deltas, Left/Right click, Scroll up/down.
    - **USB device identity** — VID / PID / MFR / Product spoofing (Logitech defaults), Randomize toggle, US/UK/DE/FR/ES layout chips; Apply only sends fields you changed.
    - **Red banner** when connected via VID 0x303A (native USB‑JTAG) — BadUSB tears down that comms channel, so the banner tells you to replug via the CH340K UART bridge port first.

### Live RSSI tracking

Whenever `trackap`, `tracksta` or `bledetect -t` is running, a banner pins to the top of the matching tab showing current dBm, a rolling sparkline (~240 samples with guide lines at −50 / −70 / −85), and min / avg / max over the window. Walk toward or away from a target and watch the line move.

## Flashing firmware from the app

The **Flash** button in the Shell tab opens a sheet that writes firmware over the same USB connection — no desktop `esptool` needed. Two modes:

**Simple flash** — pick one file and write it at offset `0x0`. Use this for a pre‑merged image.

- `.bin` — a merged firmware image.
- `.zip` — an archive containing a merged `.bin`; extracted automatically.

**Advanced flash** — tap **Advanced** to queue multiple `.bin` files at individual offsets in a single ROM session. For a typical ESP32‑S3 build that's `bootloader.bin @ 0x0`, `partition-table.bin @ 0x8000`, `app.bin @ 0x10000`; adjust for your target. Offsets are hex, editable per entry, and the dialog pre‑fills a sensible next‑offset after each Add image. Use this when your build pipeline emits separate artifacts instead of a merged image, or when you want to update just one region.

In both modes the board is reset into ROM download mode automatically; keep the USB cable connected until the sheet reports done. Works with any properly‑configured ESP32 firmware, not just GhostESP — bring your own bins from your preferred build pipeline.

For GhostESP builds from the sibling fork, grab the latest artifact from its [Actions tab](https://github.com/shad0vvfax/ghostesp/actions) and point the Flash sheet at the downloaded `.zip` (simple mode):

- **ESP32‑S3** — Lonely Binary S3 Gold: `lonely_binary.yml` workflow on the `lonely-binary-s3-gold` branch.
- **ESP32‑C5** — Waveshare ESP32‑C5‑WIFI6‑KIT‑NXRX: `waveshare_c5.yml` workflow on the `lonely-binary-s3-gold` branch. Dual‑band Wi‑Fi 6 (2.4 / 5 GHz), 16 MB flash + 8 MB PSRAM, CH343P UART + native USB.

## Build

Requires Android Studio Ladybug or newer (AGP 8.6+). First‑time project sync pulls dependencies from Maven Central and `jitpack.io` (for `usb-serial-for-android`).

```bash
./gradlew :app:assembleDebug
```

APK lands in `app/build/outputs/apk/debug/`. Install with `adb install` or sideload. GitHub Actions also builds a debug APK on every push to `main` — see the **Actions** tab → latest **Build debug APK** run → `ghostesp-debug-apk` artifact.

## Hardware notes

- USB‑C phone with USB‑OTG host mode (most modern Androids).
- Appropriate cable for your board — USB‑C to USB‑C for dual‑USB‑C dev boards, USB‑C to micro‑USB for older ones.
- **Dual‑port boards** (Lonely Binary S3 Gold, Waveshare ESP32‑C5‑WIFI6‑KIT‑NXRX):
  - **Native USB** (VID 0x303A) — the normal path. Baud‑rate agnostic. Our firmware mirrors console output here via `CONFIG_ESP_CONSOLE_SECONDARY_USB_SERIAL_JTAG=y`.
  - **UART bridge** — CH340K (VID 0x1A86 PID 0x7522) on the S3 Gold, CH343P (same VID, PIDs 0x55D3–0x55DB) on the C5 kit. Needed on the S3 when BadUSB takes the USB‑OTG peripheral for HID; on the C5 it's just an alternate console path since the C5 has no USB‑OTG. 115200 baud.
- First connect: Android asks to allow this app to access the USB device — approve.

## Legal / ethics

Many of GhostESP's features (deauth, beacon spam, BLE spam, Evil Portal, karma, DHCP starvation, SAE flood, BadUSB HID injection) are illegal to use against networks, devices or people you do not own or have explicit written permission to test. This app is a convenience interface; it does not change what the firmware will do. **Use only on your own hardware and networks, or in an authorized lab environment.**

## Roadmap

- Wireshark PCAP streaming (`capture -wireshark`) over USB to a desktop companion.
- Optional Wi‑Fi (HTTP) transport for GhostNet AP mode.
- BLE GhostLink bridge control (pair an S3 to a C5/C6 for HID over BLE — `CONFIG_HAS_BADUSB_REMOTE=y` on the C5 config, S3 as the HID injector).
- ANSI color interpretation in Terminal (warnings yellow, errors red like a real tty).
- Chip badge in the top bar (auto‑parse `chipinfo` on connect) so dual‑band vs 2.4‑only is visible before a scan.
- 802.15.4 (Thread / Zigbee / Matter) sniffer modes for the C5.
