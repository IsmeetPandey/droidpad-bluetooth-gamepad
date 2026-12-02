# DroidPad HID — Android Bluetooth HID Gamepad

[![Android CI & Release](https://github.com/ismeetpandey/droidpad-bluetooth-gamepad/actions/workflows/android-release.yml/badge.svg)](https://github.com/ismeetpandey/droidpad-bluetooth-gamepad/actions/workflows/android-release.yml)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![Android 9.0+](https://img.shields.io/badge/Android-9.0%2B%20(API%2028)-3DDC84.svg)](https://developer.android.com/reference/android/bluetooth/BluetoothHidDevice)
[![Package ID](https://img.shields.io/badge/Package-com.ismeetpandey.droidpad-00E5FF.svg)](app/build.gradle.kts)

**DroidPad HID** turns your Android phone into a low-latency, driverless wireless Bluetooth controller for Windows, Linux, macOS, Steam, and Android TV—with **no root**, **no PC companion server**, and **no USB cable** required.

Built natively on Android's `BluetoothHidDevice` API (`minSdk 28`), DroidPad HID registers a standard USB/Bluetooth HID Gamepad descriptor and streams 9-byte binary input reports directly over Bluetooth Classic.

> **Keywords:** `Android Bluetooth HID Gamepad` · `Virtual Xbox Controller Android` · `Phone to PC Bluetooth Controller` · `Non-Root BluetoothHidDevice Gamepad` · `Steam Wireless Phone Gamepad`

---

## Download Release APK

Grab the signed release build directly from GitHub:

- Go to the **[Releases](https://github.com/ismeetpandey/droidpad-bluetooth-gamepad/releases)** tab (or [`release/DroidPad-HID-v1.0.0-release.apk`](release/DroidPad-HID-v1.0.0-release.apk)) and download **`DroidPad-HID-v1.0.0-release.apk`**.
- Install on any Android 9.0+ device with Bluetooth hardware (`com.ismeetpandey.droidpad`).

---

## Key Features

- **Zero PC Software / Zero Root:** Uses Android's built-in `BluetoothHidDevice` profile (`SUBCLASS1_GAMEPAD`)—your PC sees a genuine Bluetooth wireless gamepad.
- **Zero-Allocation Hot Path:** Pre-allocated 9-byte report buffers (`HidReportEncoder.encodeInto`) with `NaN`/non-finite clamping and thread-safe `GET_REPORT` reply support.
- **Multi-Touch OLED Gamepad Canvas:** Custom dark OLED `GamepadCanvasView` supporting simultaneous dual-stick tracking, 8-way D-pad hat switch, face buttons, L1/R1 bumpers, L2/R2 triggers, L3/R3 stick clicks, and Select/Home/Start controls.
- **4 Hot-Swappable Controller Profiles:** Switch Bluetooth SDP identity, button labels, and UI accent colors on the fly via `ControllerProfile`.
- **Configurable Radial Deadzone & Haptics:** Smooth radial stick deadzone rescaling (`0%`–`35%`, persisted via `PrefsStore`) and optional tactile vibration feedback.
- **Foreground Service Stability:** `HidGamepadService` runs as a `connectedDevice` foreground service with a live Disconnect notification action and live report rate (`Hz`) HUD telemetry.

---

## Architecture

```mermaid
flowchart LR
    MA["MainActivity (Pairing Console & Settings)"] -->|"Select Profile / Deadzone / Connect"| HGS["HidGamepadService (Foreground Service)"]
    GA["GamepadActivity (Landscape Host)"] -->|"Hosts & Binds"| GCV["GamepadCanvasView (Multi-Touch Canvas)"]
    GCV -->|"GamepadState"| HGS
    HGS -->|"Transitions & Readiness"| HSM["HidStateMachine (Pure Kotlin FSM)"]
    HGS -->|"Applies Deadzone & Clamping"| IM["InputMath (Radial Deadzone & Hat Angle)"]
    IM -->|"Normalized Axes"| HRE["HidReportEncoder (9-Byte Packer)"]
    CP["ControllerProfile (4 SDP Identities)"] -->|"SDP Settings & Labels"| HGS
    CP -->|"Button Labels & Theme"| GCV
    HD["HidDescriptors (HID Report Descriptor)"] -->|"9-Byte Layout"| HRE
    HD -->|"SDP Descriptor"| BHD["BluetoothHidDevice (Android System Stack)"]
    HGS -->|"sendReport / replyReport"| BHD
```

---

## Controller Profiles (`ControllerProfile`)

| Enum ID | Display Name | Bluetooth SDP Name | Face Buttons (S/E/W/N) | Bumpers / Triggers | Center Buttons |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `UNIVERSAL_XBOX` | Universal Xbox | `DroidPad Xbox Wireless` | `A` / `B` / `X` / `Y` | `LB` / `RB` / `LT` / `RT` | `View` / `Guide` / `Menu` |
| `PLAYSTATION_STYLE` | PlayStation Style | `Wireless Controller` | `✕` / `○` / `□` / `△` | `L1` / `R1` / `L2` / `R2` | `Share` / `PS` / `Options` |
| `SWITCH_STYLE` | Switch Pro Style | `Pro Controller` | `B` / `A` / `Y` / `X` | `L` / `R` / `ZL` / `ZR` | `-` / `Home` / `+` |
| `MOBILE_ARCADE` | Mobile & Arcade | `DroidPad Turbo` | `A` / `B` / `X` / `Y` | `L1` / `R1` / `L2` / `R2` | `Coin` / `Menu` / `Start` |

---

## 9-Byte HID Report Layout (`HidDescriptors`)

Each `sendReport(device, 1, payload)` call transmits **Report ID `1`** with a **9-byte** payload matching `HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR`:

| Byte Offset | Field | Type / Range | Mapping |
| :--- | :--- | :--- | :--- |
| `0..1` | `buttonsMask` | 16-bit bitmask (`0..15`) | `GamepadButtons` bits `0..13`: South, East, West, North, L1, R1, L2, R2, Select, Start, L3, R3, Home, Misc |
| `2` | `hatSwitch` | 4-bit Hat (`0..7`, `8` = Null) + 4-bit padding | 8-way D-pad compass (`0` = N, `1` = NE, …, `7` = NW, `8` = Neutral) |
| `3` | `leftX` | Signed 8-bit (`-127..127`) | Left Stick X (`Usage X`) |
| `4` | `leftY` | Signed 8-bit (`-127..127`) | Left Stick Y (`Usage Y`) |
| `5` | `rightX` | Signed 8-bit (`-127..127`) | Right Stick X (`Usage Z`) |
| `6` | `rightY` | Signed 8-bit (`-127..127`) | Right Stick Y (`Usage Rz`) |
| `7` | `leftTrigger` | Unsigned 8-bit (`0..255`) | Left Trigger (`Usage Rx`) |
| `8` | `rightTrigger` | Unsigned 8-bit (`0..255`) | Right Trigger (`Usage Ry`) |

---

## Host Compatibility

| Host Platform | Support Status | Notes |
| :--- | :--- | :--- |
| **Windows 10 / 11 (PC & Laptops)** | Supported | Pairs via Windows Bluetooth settings; recognized as standard HID gamepad. Use **Steam Input** for automatic XInput mapping in all Steam/PC games. |
| **Linux (Ubuntu, Fedora, SteamOS / Arch)** | Supported | Native kernel `hid-generic` / `evdev` support; works out of the box with Steam, RetroArch, and SDL2 games. |
| **macOS** | Supported | Standard HID gamepad recognized by macOS Game Controller framework and emulators. |
| **Android TV / Secondary Android Device** | Supported | Pairs over Bluetooth Classic as a standard external gamepad. |
| **iOS / iPadOS** | Partial / Limited | Generic non-MFi Bluetooth HID gamepads have restricted support on iOS depending on app/OS version. |
| **Stock Physical PS4 / PS5 / Xbox / Switch Consoles** | **Not Supported Natively** | Stock consoles require proprietary vendor security handshakes or licensed chips that Android's public `BluetoothHidDevice` API does not provide. *(May work only via third-party USB Bluetooth receiver dongles such as Mayflash or 8BitDo adapters.)* |

---

## Quick Laptop Pairing Guide

1. **Install & Grant Permissions:** Open **DroidPad HID** on your phone and grant Bluetooth permissions (and Notifications on Android 13+).
2. **Choose Profile:** Select **Universal Xbox** (recommended for Windows & Steam) or your preferred `ControllerProfile`.
3. **Make Discoverable:** Tap **Make Discoverable** on the pairing console to advertise your phone over Bluetooth.
4. **Pair on PC / Laptop:** Open Bluetooth settings on Windows/Linux/macOS, add a new Bluetooth device, and select your phone / SDP name (e.g., `DroidPad Xbox Wireless`).
5. **Launch Gamepad:** Once status shows **`CONNECTED`** (or tap **Connect** next to a previously paired host), tap **Launch Gamepad** to enter the full-screen landscape controller.
6. **Steam Input Tip:** In Steam, go to **Settings → Controller** and enable **Generic Gamepad Configuration Support** (or Steam Input) so any HID layout maps cleanly to in-game XInput prompts.

---

## Permissions Explained

| Permission | Scope | Why It Is Requested |
| :--- | :--- | :--- |
| `BLUETOOTH` / `BLUETOOTH_ADMIN` | Android 9–11 (`maxSdkVersion="30"`) | Legacy Bluetooth adapter & discoverability control. |
| `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_SCAN` | Android 12+ (`neverForLocation`) | Registering the HID SDP profile, connecting to paired hosts, and advertising discoverability—**no location permission required**. |
| `POST_NOTIFICATIONS` | Android 13+ | Displays the persistent foreground service notification with a quick **Disconnect** action. |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Android 9+ / 14+ | Keeps the Bluetooth HID link alive while playing or briefly switching apps. |
| `VIBRATE` | All supported versions | Optional tactile feedback when pressing on-screen buttons. |

---

## Build From Source

### Prerequisites

- **JDK 17**
- **Android SDK 34** (`compileSdk = 34`, `buildToolsVersion = "34.0.0"`)

### Run Unit Tests & Build APKs

```bash
git clone https://github.com/ismeetpandey/droidpad-bluetooth-gamepad.git
cd droidpad-bluetooth-gamepad
./gradlew testDebugUnitTest assembleDebug
```

On Windows PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
```

### Signed Release Builds

`app/build.gradle.kts` reads release signing credentials without hardcoding secrets, checking:
1. A local gitignored `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), **or**
2. Environment variables `DROIDPAD_STORE_FILE`, `DROIDPAD_STORE_PASSWORD`, `DROIDPAD_KEY_ALIAS`, `DROIDPAD_KEY_PASSWORD`.

If neither is configured (such as fork PR builds), `assembleRelease` still succeeds as an unsigned build.

---

## Contributing & License

- Contributions are welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.
- Found a bug or pairing quirk? Open a report using our [Bug Report](.github/ISSUE_TEMPLATE/bug_report.md) or [Feature Request](.github/ISSUE_TEMPLATE/feature_request.md) templates.
- Licensed under the **Apache License 2.0** — see [LICENSE](LICENSE).
