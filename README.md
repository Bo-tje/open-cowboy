# Open Cowboy

An unofficial, 100% offline, open-source **Android & iOS** companion app for **Cowboy** electric bikes. Connects directly to your bike over Bluetooth Low Energy (Nordic UART + Modbus RTU)—no cloud account, no subscription, and no third-party BLE bloat.

> **Disclaimer:** Open Cowboy is an independent community project and is not affiliated with, endorsed by, or sponsored by Cowboy SA. Speed-limit and field-weakening tuning features are intended for private/off-road use only; you are solely responsible for complying with local e-bike laws and regulations.

## Features

- **Dark Ride Cockpit:** Edge-to-edge OLED cockpit with an animated radial speedometer & power arc, live watts, cadence, current, battery bar, and realistic range estimate (`~km` based on rolling `Wh/km`).
- **Tactile Bike Controls:** One-tap **Lock / Unlock** (properly handling `0x00`/`0x01`/`0x02`/`0x03` lock states) and **Lights ON / OFF** with haptic feedback.
- **Persistent Battery Memory:** Remembers your last-connected battery `%`, health, voltage, and cycle count when offline.
- **Background Service & Auto-Connect:** Persistent notification with quick **Lock/Unlock** and **Lights** buttons, plus automatic reconnect.
- **Android Quick Settings Tile & Home Screen Widget:** Glance at battery & estimated range or lock/unlock directly from your home screen or quick-settings shade.
- **Last Parked Location ("Find My Bike"):** Automatically drops a local GPS pin when you lock or disconnect, with one-tap navigation in Google Maps.
- **Ride Tracking & GPX Export:** Native GPS trip recorder with distance, average speed, `Wh/km` efficiency, local ride history, and GPX 1.1 export (with `<power>` and `<cadence>` extensions).
- **Motor & PCB Tuning:** One-tap presets (**Street 25 km/h**, **Eco**, **Sport 30**, **Untamed**), custom speed limit / field weakening sliders, flash persistence, and PCB controls (top-tube LED brightness, auto-off timer, brake sensitivity).
- **Thermal & Voltage Alerts:** Warns if motor/controller temperature hits `≥ 75°C` or pack voltage sags below `32.5 V`.
- **Developer Tools:** Built-in raw Modbus Register Inspector (`0x01` Motor, `0x02` BMS, `0x03` Light, `0x04` BMS V2, `0x0A` PCB) and live TX/RX hex frame log tucked under **Bike → Developer Tools**.

## Supported Bikes

All Cowboy generations share the same BLE GATT services (`6E400001` Nordic UART + `C0B0A000` Lock) and ASI BAC Modbus protocol:

| Model | Status | BMS Slave |
| :--- | :--- | :--- |
| **Cowboy C1 / C1+** | Tested on real C1+ hardware | `0x02` Smart BMS / PCB + Motor + BLE fallback |
| **Cowboy C2 / C3** | Protocol compatible (community testing welcome) | `0x02` Smart BMS |
| **Cowboy C4 / Classic / Cruiser / Cross** | Protocol compatible (auto-detects BMS V2) | `0x04` Smart BMS V2 (10S cell voltages) |

## Getting Started

### Option 1: Install Prebuilt APK (Easiest)
1. Download the latest `open-cowboy-v*.apk` from the [**Releases**](../../releases) page on your Android phone and install it (allow "Install unknown apps" if prompted).
2. Pair your Cowboy bike in your Android phone's **Bluetooth settings** first (using your bike's pairing passkey).
3. Close the official Cowboy app (the bike only allows one active BLE connection at a time), then open **Open Cowboy** and select your bike on the **Bike** tab.

### Option 2: Build from Source

**Android** (requires JDK 17 & Android SDK 35, `minSdk = 26`):
```bash
cd android
./gradlew testDebugUnitTest assembleDebug
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
```

**iOS** (requires macOS, Xcode 15+, iOS 16+ — or download the unsigned `open-cowboy-v*.ipa` from [**Releases**](../../releases) and sideload via AltStore / SideStore / Sideloadly):
```bash
cd ios
brew install xcodegen
xcodegen generate
open OpenCowboy.xcodeproj
```

## License

[MIT](LICENSE)
