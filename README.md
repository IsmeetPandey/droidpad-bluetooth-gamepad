# DroidPad v3.1.3 — Universal 4-in-1 Bluetooth HID (Pad + Pad+ GTA/Web Hybrid + K+M + Desk) & XInput Bridge

[![Android CI & Release](https://github.com/ismeetpandey/droidpad-bluetooth-gamepad/actions/workflows/android-release.yml/badge.svg)](https://github.com/ismeetpandey/droidpad-bluetooth-gamepad/actions/workflows/android-release.yml)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![Android 9.0+](https://img.shields.io/badge/Android-9.0%2B%20(API%2028)-3DDC84.svg)](https://developer.android.com/reference/android/bluetooth/BluetoothHidDevice)
[![Package ID](https://img.shields.io/badge/Package-com.ismeetpandey.droidpad-00E5FF.svg)](app/build.gradle.kts)

**DroidPad** turns your Android phone into a low-latency, **100% wireless** pro game controller with **zero USB cables** and **no root** required, powered by a **Bluetooth-First + Universal XInput Architecture**:

1. **Bluetooth Classic HID (`BLUETOOTH_HID` — Default & Zero-Wi-Fi):** Zero-driver, zero-Wi-Fi standard HID gamepad over Android's native `BluetoothHidDevice` API (`minSdk 28`) for Android-to-Android, Windows, Linux, macOS, Steam, and Android TV — with **Zero-Step BT Auto-Pipeline**, **OS-Synced Pro / Racing / Arcade Input Physics**, **Live Connection Trace & Copy Inspector**, and **125 Hz coalesced BT HID report pacing**.
2. **Windows Bluetooth DirectInput -> Xbox 360 XInput Bridge + Browser Racing / Desktop Nav (`DroidPad-XInput-Bridge-win64.exe`):** Automatically detects DroidPad's Bluetooth HID reports with dynamic Windows axis bounds calibration (`winmm` `JOYCAPSW`) and presents a native **Xbox 360 (XInput + `navigator.getGamepads()` standard)** controller on Windows 10/11. Press **`Select + Start`** together anytime to toggle **Browser Racing (`WASD` + Arrows + Gas/Brake `RT/LT` triggers for games like CrazyGames Crazy Grand Prix) & YouTube/Desktop Nav**.
3. **Same-Wi-Fi Xbox 360 XInput Bridge (`WIFI_XINPUT`):** Ultra-low-latency UDP option over local Wi-Fi (`20-byte DP` input packets + `6-byte DR` bidirectional dual-motor rumble).

> **Keywords:** `Android Bluetooth HID Gamepad` · `AMOLED Pure Black Gamepad` · `Bluetooth DirectInput to XInput Bridge` · `Virtual Xbox 360 Controller Android` · `Non-Root BluetoothHidDevice Gamepad` · `Gyro Aim Phone Controller`

---

## Downloads (v3.1.3)

Grab the release builds directly from the **[GitHub Releases](https://github.com/ismeetpandey/droidpad-bluetooth-gamepad/releases)** tab:

| Component | File / Link | Platform | Notes |
| :--- | :--- | :--- | :--- |
| **Android App (Signed APK)** | [`DroidPad-HID-v3.1.3-release.apk`](release/DroidPad-HID-v3.1.3-release.apk) | Android 9.0+ (`API 28+`) | Package `com.ismeetpandey.droidpad`. Adds **`Mode: Pad+` (`WEB_HYBRID`)** directly in the HUD pill for GTA 3 (`re3.wasm`), browser ports, Minecraft & desktop apps with zero PC software, plus all `v3.1.2` connection-indicator and state-audit fixes. |
| **Windows XInput & Desktop Bridge** | `DroidPad-XInput-Bridge-win64.exe` (GitHub Release) or [`pc-receiver/Run-DroidPad-XInput-Bridge.bat`](pc-receiver/Run-DroidPad-XInput-Bridge.bat) | Windows 10 / 11 (64-bit) | Bridges **Bluetooth HID** (zero Wi-Fi!) or **Same-Wi-Fi UDP** into a native **Xbox 360 (XInput)** controller + `Select + Start` **Browser Racing (`WASD`/Arrows/Gas/Brake)** & YouTube Nav. Requires [`ViGEmBus`](https://github.com/nefarius/ViGEmBus/releases). |

See [`pc-receiver/README.md`](pc-receiver/README.md) for Windows firewall ports (`UDP 41891` discovery, `UDP 41892` data/rumble) and CLI options.

---

## What's New in v3.1.3 (`Mode: Pad+` — Universal GTA 3 & Web Gamepad Layer)

- **1-Tap `Mode: Pad+` (`HidInputMode.WEB_HYBRID`, `CompositeHidMapper`):** Built directly into DroidPad's top-bar `Mode` toggle (`Pad` -> `Pad+` -> `K+M` -> `Desk`) for zero-PC-software compatibility across browser ports (`iii.quenq.com` GTA 3 `Method=0`), Minecraft Web, Poki/CrazyGames, and PC apps that ignore unmapped Bluetooth pads:
  - **Left Stick -> `W/A/S/D`** · **D-Pad -> Arrow Keys** · **Right Stick / Gyro -> `62.5 Hz` Relative Mouse Look (`dx/dy`)**
  - **`A` -> `Left Shift` (Sprint / Horn)** · **`X` -> `Space` (Jump / Handbrake)** · **`Y` -> `F` (Enter / Exit Car)** · **`B` / `R2` -> `Left Click` (Fire / Fist)** · **`L2` -> `Right Click` (Aim / Handbrake)** · **`R3` -> `Middle Click` (Look Behind)** · **`L1`/`R1` -> Scroll Wheel (Weapon Cycle)** · **`Select` -> `C` (Camera)** · **`Start` -> `Esc` (Pause Menu)** · **`L3` -> `R` (Radio)** · **`Home` -> `Enter`**.
- **Conflict-Free Design:** Keeping `Mode: Pad` (Pure Gamepad HID) separate from `Mode: Pad+` avoids double-`Escape` / 2x-camera collisions on wrappers like GTA San Andreas (`san.quenq.com/pad.mjs`), Steam, emulators, and the Xbox 360 Bridge.

## What's New in v3.1.2 (HUD Indicator Root-Cause Fix & Full State Audit Hardening)

- **Fixed Indicator Staying on `BT • Ready to Pair` After Connection (`HidGamepadService`, `HidStateMachine`, `GamepadActivity`):**
  - `connectDeviceOnBtExecutor()` now checks `proxy.getConnectionState(target)` both before and after `proxy.connect(target)` and promotes `STATE_CONNECTED` directly via `promoteConnectedDeviceLocked()`, preventing `proxy.connect()` returning `false` on an already-connected host from snapping state back to `READY` (`Ready to Pair`).
  - `onConnectionStateChanged()` now accepts `STATE_CONNECTED` even before `onAppStatusChanged(registered = true)` finishes, and `btReceiver` subscribes to `BluetoothHidDevice.ACTION_CONNECTION_STATE_CHANGED` + `ACL_CONNECTED/DISCONNECTED` for zero-delay HUD updates.
  - `setProfile()` no longer calls `onProfileSwapRequested()` when the effective profile did not change; `GamepadActivity.onServiceConnected()` calls `syncConnectionStateNow()` after session resume; `sendEmptyReport()` uses `forceFlush = true`; `WifiDiscoveryManager.stop()` no longer blocks the UI thread with `join(250)`.

## What's New in v3.1.1 (HUD Status Sync Fix & Full XInput + Composite Compatibility)

- **Fixed Top HUD Indicator Showing `BT • Ready to Pair` While Connected (`HidGamepadService`, `HidStateMachine`, `GamepadActivity`, `GamepadCanvasView`):**
  - `findConnectedHidDeviceOnProxy()` now checks both `proxy.connectedDevices` and `bondedDevices` via `proxy.getConnectionState(...)` so MediaTek/OEM Bluetooth stacks never drop live connected hosts from UI status.
  - `hzTicker` now compares full HUD state signatures (`state`, `deviceAddress`, `transportMode`, `wifiState`, `hidInputMode`) so status transitions always update the HUD even at `0 Hz` idle.
  - Sending reports while UI temporarily says `READY` (`shouldSelfHealBtConnectionOnSend`) immediately triggers throttled OS reconciliation, and returning/focusing `GamepadActivity` calls `syncConnectionStateNow()`.
- **Auto-Dependency PC XInput Launcher ([Run-DroidPad-XInput-Bridge.bat](pc-receiver/Run-DroidPad-XInput-Bridge.bat)):** Automatically installs `vgamepad` when missing so running `Run-DroidPad-XInput-Bridge.bat` (with `ViGEmBus`) instantly turns DroidPad's Bluetooth HID into a native **Xbox 360 (`xinput1_4.dll` + `Windows.Gaming.Input.Gamepad`)** controller for **Minecraft for Windows (Bedrock)**, **`standard` Browser Gamepad API ports**, and **all Xbox-only PC games**.

## What's New in v3.1.0 (Universal 4-in-1 Composite Bluetooth HID — Works Everywhere Without Extra Setup)

- **4-in-1 Composite Bluetooth HID Descriptor (`HidDescriptors`, `HidInputMode`, `CompositeHidMapper`, `HidGamepadService`):** Registers a byte-aligned multi-collection Bluetooth HID device (`SUBCLASS1_COMBO`) with **Report ID 1 (Gamepad, 9B)**, **Report ID 2 (NKRO Keyboard + LEDs, 8B)**, **Report ID 3 (Relative Mouse + Scroll Wheel, 4B)**, and **Report ID 4 (Consumer Media Control, 2B)** so one Bluetooth pairing enumerates native **Controller + Keyboard + Mouse + Media Remote** across Windows, macOS, Linux, Android TV, and iPadOS with zero extra PC drivers.
- **1-Tap In-Game `Mode: Pad / K+M / Desk` Pill (`GamepadCanvasView`, `GamepadActivity`):**
  - **`Pad` (Standard Gamepad):** 16 buttons + Hat + 5 centered `0..254` axes for DirectInput, HTML5 Gamepad API, emulators, Steam, and Xbox 360 Bridge.
  - **`K+M` (PC Key + Mouse):** Left Stick = `W/A/S/D`, Right Stick / Gyro = smooth `62.5 Hz` hardware Mouse Aim (`dx/dy`), `R2/L2` = Left/Right Click, `A` = `Space`, `B` = `C`, `X` = `R`, `Y` = `F`, `L1/R1` = `Q/E`, `L3` = `Shift`, `D-Pad` = Arrows — works immediately in keyboard+mouse PC and browser games with zero PC software.
  - **`Desk` (Desktop, Browser & Media Remote):** Right Stick = Mouse Pointer, `A/B` = Left/Right Click, `L1/R1` = Mouse Scroll Wheel, `X` = Play/Pause, `Y` = Fullscreen (`F`), `L2/R2` = Volume `-/+`, `Select/Start` = Back / Escape.
  *(Forget & re-pair DroidPad once in Windows Bluetooth Settings so Windows enumerates all 4 HID collections cleanly.)*

## What's New in v3.0.1 (Mid-Game Connection Drop Fix & Right Stick Clearance)

- **Mid-Game HID Input Drop & Silent Channel Stall Fix (`HidGamepadService`, `HidStateMachine`, `GamepadCanvasView`):**
  - Fixed `lastReportBuffer` being overwritten before `proxy.sendReport(...)` returned `true`, which could cause `BtReportPacer` to permanently drop an unsent press/release or stick deflection after brief Bluetooth backpressure; failed sends now schedule an automatic `14 ms` retry and dispatch an immutable payload copy.
  - Added automatic detection and recovery (`shouldRecoverWedgedBtChannel`) when Android's Bluetooth HID L2CAP Interrupt channel wedges (`sendReport()` fails `8`+ consecutive times) even while `proxy.getConnectionState()` still falsely reports `STATE_CONNECTED`, cycling and reconnecting the link cleanly without restarting the app.
  - Added non-reference-counted `PowerManager.PARTIAL_WAKE_LOCK` (`DroidPad:HidSession`) while actively connected so CPU/Bluetooth/Wi-Fi schedulers do not throttle mid-game.
  - Added unconditional orphaned-pointer pruning at `ACTION_DOWN` and `ACTION_POINTER_DOWN` in `GamepadCanvasView` so edge swipes or palm rejection cannot lock touch zones mid-game.
- **Right Stick Moved Left & Zero Button Overlap (`ControllerLayoutScale.solveProLayout`, `GamepadCanvasView`):** Shifted the Right Analog Stick (`rightStickX < 0.60w`) leftward away from `West (X)` and enforced positive pixel clearance between Left Stick, D-Pad, Right Stick, ABXY diamond, floating stick zones, and `L3/R3` pockets across 16:9, 20:9, 21:9, and tablet aspect ratios.

## What's New in v3.0.0 (REA Reverse-Engineered Fixes & Console Flagship Dark Redesign)

- **Unsigned Centered `0..254` (`127` Neutral) 5-Axis HID Descriptor (`HidDescriptors`, `HidReportEncoder`, `BtReportPacer`, `InputMath`):** Deep reverse-engineering (`REA`) of compiled `v2.9.3` bytecode and Chromium's `RawInputGamepadDeviceWin` revealed that signed `-127..127` axes with implicit `PhysicalMin = 0, PhysicalMax = 0` triggered Windows `HidP_GetScaledUsageValue` signed-magnitude/raw wraparound issues in browser gamepads. All 5 analog axes (`X, Y, Z, Rz, Rx`) now explicitly declare `LogicalMin = 0, LogicalMax = 254` AND `PhysicalMin = 0, PhysicalMax = 254` with neutral rest byte `127` (`0x7F`), mapping symmetrically across `[0, 127, 254] -> [-1.0, 0.0, +1.0]` with zero resting drift or wraparound *(forget & re-pair DroidPad once on Windows so Windows reloads the updated descriptor)*.
- **Guaranteed Cold "Bluetooth Already ON" Conflict Prompt (`HidGamepadService`, `BtAutoPipeline`, `MainActivity`):** Tracks `startedWithBtAlreadyOn` cleanly from service cold-start until Bluetooth cycles OFF or reaches `CONNECTED`, prompting **"Bluetooth Was Already ON -> Turn Off BT & Restart"** instead of silently hanging when Android already held Bluetooth active at launch.
- **Complete From-Scratch Console Flagship Dark UI/UX & GPU Gamepad Canvas:**
  - **Setup Cockpit (`activity_main.xml`, `ConsoleOrbView.kt`, `MainActivity.kt`):** Sleek obsidian cockpit with a fixed telemetry header, animated `ConsoleOrbView` status ring, 3 structured workspace tabs (**Connect** / **Tune** / **Identity**), and a sticky bottom launch dock.
  - **Hardware-Grade GPU Gamepad Surface (`GamepadCanvasView.kt`):** Pre-allocated zero-frame-alloc `RadialGradient` stick underglow halos, cardinal gimbal reticle ticks, concave brushed thumbstick caps, satin D-pad dish, illuminated ABXY domes, 52% pedal actuation markers, and smoked-glass HUD pills.
  - **Landscape Dual-Column Quick-Connect Drawer (`overlay_wireless_connection.xml`):** Uncluttered 2-column in-game panel for transport switching, pairing, tuning, and trace diagnostics without scrolling.

## What's New in v2.9.3 (Right-Stick Vertical Chromium Fix & Full State Audit)

- **Right Stick Up/Down Restored in Chromium & Browser Games (`HidDescriptors`, `HidReportEncoder`, `bt_xinput_bridge.py`):** In `v2.9.2`, removing unipolar triggers (`Rx`/`Ry`) fixed `-1.0` cursor drift but caused Chromium `RawInputGamepadDeviceWin` (`axis_index = Usage - 0x30`) to leave `axes[3]` empty while putting `Rz` at `axes[5]` — so the right joystick worked left/right (`Z`/`axes[2]`) but not up/down in browser games like GTA San Andreas. `v2.9.3` declares a **signed `-127..127` `Rx` (`0x33`) axis in Byte 7 mirroring `rightY`** alongside `Rz` (`0x35`), keeping every axis at exact `0.0` rest (`zero upward drift`) while restoring full Right-Stick Up/Down across Chromium, Windows DirectInput, `winmm`, and Android (`bt_xinput_bridge.py` requires 6 axes for analog trigger pairs so 5-axis signed `Rx` never triggers half-`LT`). *(Forget & re-pair DroidPad once on Windows so Windows reloads the updated descriptor.)*
- **Full `/state-audit` Hardening Across Android & PC Bridge:**
  - **Bluetooth & Lifecycle FSM (`HidGamepadService`, `HidStateMachine`, `BtAutoPipeline`):** Fixed mode-switch `suppressAutoReconnect` lockout, stale `WIFI_XINPUT` BT connection acceptance/reconciliation, delayed `unregisterApp()` retry-kill races, stuck `ERROR` / `pendingAutoReEnableAfterOff` states, blocking `reportLock` IPC during `onBtSendFailed`, and explicit `RETRY_HID` / `BT_OFF` / `HID_ERROR` UI states.
  - **Wi-Fi, Touch, Gyro & Haptics (`WifiXInputTransport`, `WifiDiscoveryManager`, `RumbleController`, `GamepadCanvasView`, `GamepadActivity`, `MainActivity`):** Serialized `RumbleController`, switched Wi-Fi watchdogs to monotonic `elapsedRealtime()`, validated `DR` peer IP/port, prevented rapid-reopen `BindException`, guarded multi-touch single-zone collisions, added `wheelAnchorAngleRad` / `onDetachedFromWindow` / cancelled volume-key release cleanup, and reset tilt baseline across rotation changes.
  - **PC Receiver (`desktop_nav.py`, `receiver.py`, `bt_xinput_bridge.py`):** Added `DesktopNavigator.reset()`, released held keys & blocked asymmetric `Select+Start` leak, blocked post-disconnect UDP ghost resurrection and cross-IP hijack, arbitrated Wi-Fi vs BT Bridge active source ownership, and filtered out all `VID_045E` Microsoft wireless controllers.

## What's New in v2.9.2 (Zero Browser/Windows Cursor Drift & Connected UI Sync)

- **Browser & Windows Zero-Drift HID Descriptor (`HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR`):** Live Chromium (`navigator.getGamepads()`) verification showed that any unipolar `0..255` trigger axis resting at `0` normalizes to `-1.0` on `axes[3]` / `axes[4]` in Chromium `RawInputGamepadDeviceWin`, dragging browser virtual cursors and DirectInput cameras straight UP. Replacing Bytes 7–8 with constant padding while mapping `L2/R2` onto standard digital Buttons 7 & 8 keeps every stick & browser axis (`axes[0..8]`) at exact `0.0` rest *(forget & re-pair DroidPad once on Windows so Windows reloads the updated descriptor)*.
- **Connected Status UI Glitch Fix (`BtAutoPipeline.resolveDiscoverableButtonMode` / `resolveBroadcastBadgeMode`, `MainActivity`, `WirelessConnectionOverlay`):** Fixed the bug where `Preparing HID…` or `✓ Ready to Pair as Controller` could still show even after the controller was already `CONNECTED`. Now connected hosts display `✓ Connected to <Host> (<Identity>)` and `Pair New Device`.

- **Windows Zero-Drift HID Triggers (`HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR` + `bt_xinput_bridge.py`):** Replaced Generic Desktop `Rx`/`Ry` (`0x33`/`0x34`) on Bytes 7–8 with standard **Simulation Controls (`0x02`) `Brake` (`0xC5`) & `Accelerator` (`0xC4`)** plus 4-axis/button `L2/R2` safety in the PC bridge. Eliminates Windows DirectInput's resting `-1.0` camera/scroll-up bug in **GTA San Andreas**, **Minecraft**, and Windows menus *(forget & re-pair DroidPad once on Windows so Windows reloads the updated SDP descriptor)*.
- **Smart "Bluetooth Already ON" Conflict Detector (`BtAutoPipeline.shouldPromptBtAlreadyOnConflict` + `MainActivity`):** When Bluetooth was already ON before launch and hits an OS-level name refresh requirement (`NEEDS_BT_CYCLE` on Android 13+) or another app's HID slot error (`HidConnectionState.ERROR`), DroidPad prompts once to toggle Bluetooth OFF → ON and auto-resumes with no app restart needed (verified sessions stay zero-interruption).

- **Real Circular Racing Steering & Pedal Physics (`LayoutInputOptimizer` + `GamepadCanvasView`):** `RACING_WHEEL` now supports true circular `atan2` rotation around the wheel hub (`±110°` lock, progressive curve, haptic lock notches, `2.5%` micro-deadzone cap), and tall Brake/Gas pedals engage at `>= 52%` on lower/mid thumb presses up to `100%`.
- **Arcade Dual Hat + Analog Stick Mapping (`ControlLayout.ARCADE_FIGHTER`):** Moving the 8-way arcade stick simultaneously drives standard Hat Switch (`0..7`) AND synced `leftX/leftY`, working across both D-pad fighters and Left-Stick games.
- **Unified Pro Standard Deadzone (`PRO_STANDARD` + `GamepadActivity`):** Applies radial deadzone consistently before both rendering and transmission (avoiding visual/report mismatch and double deadzone).
- **Windows Driver Bounds Calibration & Keyboard Browser Drive (`bt_xinput_bridge.py` + `desktop_nav.py`):** Dynamically scales `JOYCAPSW` bounds (`0..255` or `0..65535`) for Windows 10/11 Bluetooth HID drivers, and adds `RT/LT -> W/S + Up/Down`, `Stick -> A/D + Left/Right`, `LB -> Shift`, `RB/A -> Space` inside `Select + Start` mode for keyboard-only web games like CrazyGames *Crazy Grand Prix*.

## Earlier Highlights (`v2.8.2` – `v2.5.0`)

- **Redesigned OLED Console UI/UX (`activity_main.xml` + `MainActivity` + `colors.xml`):** Replaced stacked duplicate text checklists and banners with an integrated **Hero Telemetry Card + Horizontal 3-Step Visual Progress Pipeline (`1 · BT Radio` → `2 · HID Profile` → `3 · Host Link`)**, subtle angular cyan glass-steel depth (`bg_hero_card.xml`), and clean grouped controls.
- **Built-In Live Connection Trace & 1-Tap Copy (`ConnectionTraceLog` + `Trace` Inspector):** Captures timestamped `BT_STATE`, `PROXY`, `HID_REG` (`nullQos`), `CONN`, `OS_CONN`, and `TIMEOUT` events inside `HidGamepadService`; tap **`Trace`** right in the Hero header (or inside Advanced) to inspect live diagnostics and copy to clipboard in one tap.
- **Cold-Boot Connect Auto-Retry (`BtAutoPipeline.shouldRetryColdConnect` + `HidGamepadService`):** Automatically performs a `450 ms` retry when `proxy.connect()` transiently rejects inside the cold Bluetooth radio warmup window, plus syncs `tryAutoCycleBluetooth()` in [`WirelessConnectionOverlay`](app/src/main/java/com/ismeetpandey/droidpad/ui/WirelessConnectionOverlay.kt).

## Earlier Highlights (`v2.8.1` – `v2.5.0`)

- **v2.8.0 (Zero Ghost Stick Drift & Lower BT Latency):** [`PointerSlotSanitizer`](app/src/main/java/com/ismeetpandey/droidpad/hid/PointerSlotSanitizer.kt) multi-touch orphan pruning, `BtReportPacer` (`125 Hz` analog coalescing + `0 ms` buttons/neutral + `9 ms` trailing flush), `null` `outQos` default, `onSetProtocol`, and `6500 ms` `CONNECTING` timeout.

- **Zero One-Direction Joystick Drift (`GamepadCanvasView` + `PointerSlotSanitizer`):** Actively prunes orphaned multi-touch pointers dropped silently by OS/navigation gestures during `ACTION_MOVE` and `ACTION_POINTER_UP`, and unconditionally resets all stick/trigger/button slots on final `ACTION_UP`.
- **Android-to-Android Bluetooth HID Reliability (`HidGamepadService`):** Starts HID registration with `null` `outQos` L2CAP negotiation by default (matching Windows/Android peer stacks), implements `onSetProtocol(...)`, and enforces a `6500 ms` outgoing `CONNECTING` timeout preserving `READY` so missed OS callbacks never leave the UI hung.
- **Lower Bluetooth HID Input Latency (`BtReportPacer` + Trailing Flush):** Coalesces high-Hz (120–240 Hz) duplicate quantized frames and paces analog-only deltas at `>= 8 ms` (125 Hz) while dispatching digital buttons, D-pad edges, and neutral center releases at `0 ms`, followed by a `9 ms` trailing flush so resting thumbstick releases always land.
- **1-Tap Connect & Play + Auto BT Cycle (`MainActivity`):** Tapping Connect/Reconnect or completing Step 3 with Instant Launch enabled automatically opens the controller canvas, and hero/discoverable CTAs invoke `tryAutoEnableBluetooth()` / `tryAutoCycleBluetooth()` on supported Android versions before falling back to system dialogs.

## Earlier Highlights (`v2.7.1` – `v2.5.0`)

- **v2.7.1 (AMOLED Pure Black, Haptics & Safe Exit):** Pure `#000000` AMOLED canvas/HUD surfaces, enlarged balanced buttons, crisp touch haptics, `Leave Gamepad?` confirmation dialog, and automatic BT identity cleanup on exit/task removal.

- **3-Step Setup Checklist & Strictly Gated Gamepad Launch (`LaunchFlowDecider.canOpenController` + `MainActivity`):** The gamepad canvas button (`btnLaunchGamepad`) now remains locked with actionable step labels until **Step 1 (Permissions & Radio)**, **Step 2 (HID Registered / Controller Identity Verified)**, and **Step 3 (Live Connected Host)** all turn green.
- **No More `"Registering HID profile…"` Hang (`HidGamepadService`):** Added automatic `3000 ms` proxy acquisition & `2500 ms` registration timeouts with dual-mode `outQos` negotiation (alternating `64 B` L2CAP bucket settings and `null` QoS across retries), automatic adoption of OS-connected `BluetoothHidDevice` hosts, and a one-tap **Retry HID** button inside the checklist.
- **Zero Ghost `"Connected to <Old Laptop>"` Status:** `HidGamepadService` actively verifies `BluetoothHidDevice.getConnectionState(activeDevice)` during environment refreshes and every `1000 ms` tick, immediately clearing stale device names if a previously paired laptop disconnects silently.

## Earlier Highlights (`v2.5.1` – `v2.5.0`)

- **Windows BT HID Gamepad Handshake & L2CAP Driver Fixes (`HidGamepadService` + `HidStateMachine`):**
  - Removed restrictive `tokenBucketSize=9` `outQos` parameter during `BluetoothHidDevice.registerApp(...)` (passing default `null` L2CAP negotiation) so Windows Intel/Realtek/MediaTek Bluetooth adapters never drop/stall 10–11 byte HID reports.
  - Sends an immediate neutral HID report right upon `STATE_CONNECTED` + runs a 250 ms Bluetooth HID idle heartbeat (`btKeepaliveRunnable`) to keep Windows `hidbth.sys` and PC game polling active without Selective Suspend drops.
  - Fixed `onGetReport` (`resolveGetReportReplyId`) to reply with `Report ID 1` cleanly when a host requests ID `0`, and added `btConsecutiveSendFailures` (`shouldReconcileStaleBtLink`) so dead L2CAP channels never display a stale `"Connected"` badge.
  - Clarified BT DirectInput vs. Same-Wi-Fi XInput compatibility in the Bluetooth host panel (`bt_spoof_tip`).

- **Fixed Intermittent Minimize / Lock / Stop-Working Drops (`HidGamepadService` + `LaunchFlowDecider`):** Minimizing or temporarily backgrounding DroidPad while idle no longer calls `stopSelf()` on a bound service (`DEMOTE_NOTIFICATION_ONLY` removes only the notification while preserving `btExecutor` and proxies). Re-entering `GamepadActivity` now clears prior exit/disconnect auto-reconnect latches cleanly via `resumeSessionForGameplay()`, validates live service binders (`isAlive()`), and consolidates 5 separate `onResume` calls into one idempotent sync.
- **Smart Setup-First Launch Routing (`LaunchFlowDecider`):** Instant-launch now skips straight into the controller canvas only when permissions AND a ready host target exist (Bluetooth ON + bonded paired host + healthy identity, or saved Wi-Fi host IP); otherwise DroidPad opens the Console Setup Hub so users never land on an unpaired empty controller. Disconnected HUD pills clearly display `"Tap to Connect"`.
- **Screen-Size Calibrated Button & Stick Scaling (`ControllerLayoutScale`):** Controls now scale proportionally to physical screen `dp` and aspect ratio across `Pro Standard`, `Racing Wheel`, and `Arcade Fighter`—larger phones/tablets get bigger face buttons, `L3`/`R3`, D-pad, triggers, and sticks while compact screens stay comfortable with zero button overlap.
- **HID-Gated Discoverability (`Discoverable` Lock):** `Make Discoverable` (`ACTION_REQUEST_DISCOVERABLE`) is blocked until `BluetoothHidDevice` finishes `SUBCLASS2_GAMEPAD` SDP registration (`READY`/`CONNECTED`) AND verified controller identity (`VERIFIED_CONTROLLER`), preventing premature advertising that previously caused Windows to fall back to generic Mobile or TV icons. If Bluetooth is off or needs a cycle, the button switches to **Turn On BT** or **Cycle BT First**.
- **Restart-to-Apply Controller Identity Lock:** Changing Bluetooth controller identity (`Auto Best`, `Xbox`, `PS`, `Switch`, `Arcade`, or `Spoof Controller Name`) now requires a confirmation dialog (**Restart & Apply**) that cleanly unregisters HID SDP, restores the BT adapter name, stops `HidGamepadService`, and relaunches `MainActivity` so no mid-session profile swap leaves stale metadata. Mid-game identity swapping inside the in-canvas `WirelessConnectionOverlay` is locked out (`Locked Identity: ...`).
- **Streamlined Settings & Unified Haptics/Rumble:** Merged separate `Xbox Rumble` and `Tactile Haptics` switches into a single **Haptics & Controller Rumble** toggle with an inline **Test** button, and tucked identity presets, BT name spoofing, **Keep Screen On**, and **Lock Landscape Orientation** into a collapsed **Advanced & Controller Identity ▸** drawer.
- **Honest Non-Root Windows Category Behavior:** Stock non-root Android exposes no public API (`BluetoothAdapter` / `BluetoothClass`) to override the base radio Class of Device (`CoD`) or leave Windows *"Add a device"* Section 1 (`Bluetooth — Mice, keyboards, pens, audio...`), so laptops may still list the phone under Section 1 before attaching the `HID-compliant game controller` driver underneath once paired while `SUBCLASS2_GAMEPAD` is active.

---

## Earlier Releases (`v2.4.0` – `v2.1.0`)

- **End-to-End Flow & Gameplay Fixes (v2.4.0):** Android 12–16 async BT rename grace (`1200ms`), inbound Windows pair persistence + profile swap auto-reconnect, multi-subnet Wi-Fi auto-discovery + Windows firewall assistant, and floating stick / circular face button / MEMS `GYRO_AIM` ergonomics.

- **Auto-Best Controller Metadata + Guided BT Turn-On & OFF→ON Identity Recovery (v2.3.0):**
  - **Auto-Best Metadata (`autoBestMetadataEnabled`):** Enabled by default (`Auto Best Metadata (Xbox HID)` chip in Settings and the in-canvas Wireless Overlay) so DroidPad automatically picks optimal controller metadata (`Xbox Wireless Controller`, `Microsoft`, `SUBCLASS2_GAMEPAD`) out of the box while still allowing one-tap manual selection of PlayStation, Switch, or Arcade profiles.
  - **Live Identity Health Monitor (`BtIdentityMonitor`) & Drift Detection:** Listens to `BluetoothAdapter.ACTION_LOCAL_NAME_CHANGED` alongside adapter state changes to detect OEM rename blocks (`OEM_RENAME_BLOCKED`), runtime name drift, or when Bluetooth was already ON during a rename (`NEEDS_BT_CYCLE`).
  - **Guided Turn-On BT & OFF→ON Recovery with Auto-Reconnect:** Contextual recovery banner cards (`MainActivity` & `WirelessConnectionOverlay`) and synced Hero Action button (`Turn On BT` / `Cycle BT`) walk you through turning Bluetooth ON (`ACTION_REQUEST_ENABLE`) or cycling Bluetooth **OFF → ON** (`AWAITING_BT_ON` → `VERIFIED_CONTROLLER`) without prematurely reverting your spoofed name, then automatically re-register HID SDP and reconnect your last paired host once `READY`.
- **Controller Bluetooth Identity Spoofing + Safe Auto-Restore (v2.2.0):** When **Spoof Controller Name** is enabled in Bluetooth HID mode, DroidPad automatically backs up your phone's real Bluetooth adapter name and broadcasts as the selected controller identity (`Xbox Wireless Controller`, `DualSense Wireless Controller`, `Pro Controller`, or `DroidPad Controller`) alongside matching HID SDP metadata before registering or becoming discoverable. On explicit Disconnect, switching to **Same-Wi-Fi Xbox**, turning Spoof off, or closing/removing the app task, DroidPad automatically restores your phone's original Bluetooth name.
  - **Honest Non-Root Platform Caveat:** On stock unrooted Android, public APIs cannot modify the Bluetooth Class of Device (`CoD`) or emulate Microsoft/Sony hardware `VID`/`PID` (`VID_045E` / `VID_054C`) over Bluetooth, and some OEM ROMs may block `BluetoothAdapter.setName()` (the live **Broadcast Name** badge turns amber if unchanged). If Windows previously paired with your phone and cached its old phone name, remove the old Bluetooth device on Windows and re-pair. For full native **Microsoft Xbox 360 (`VID_045E`)** device identity + dual-motor rumble in every PC game, use **Same-Wi-Fi Xbox**.
- **Obsidian Hardware Console UI (Taste UI) & Ergonomic Tuning:** High-contrast obsidian console interface across Settings (`MainActivity`) and the in-canvas **Wireless Connection Overlay**, featuring live telemetry pulse, **Invert Gyro Y**, **Keep Screen On**, **Lock Landscape Orientation**, and one-tap **Test Rumble / Haptics**.
- **Hardened Minimize, Task-Removal & Multi-Touch Reliability:** Scoped `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY`) during active Wi-Fi XInput sessions, bounded `onTaskRemoved` transport/executor cleanup, exclusive transport switching (tearing down the outgoing transport before activating the incoming one), clean notification dismissal when disconnecting or minimizing idle, and full multi-touch pointer recomputation across sticks, triggers, and face buttons.

- **Dual Wireless Transports (`TransportMode`):** Switch seamlessly between **Bluetooth Classic HID** (`BLUETOOTH_HID`) and **Same-Wi-Fi XInput Bridge** (`WIFI_XINPUT`) from Settings or the in-canvas **Wireless Connection Overlay**.
- **Instant-Launch UX:** Opens directly into the full-screen landscape controller (`GamepadActivity`) once permissions are granted (toggleable via **Instant-Launch** in Settings). Tap the top **Wireless HUD Pill** anytime to connect/switch hosts or adjust layouts without leaving the session.
- **3 Distinct Control Layouts (`ControlLayout`):**
  - `PRO_STANDARD` (**Pro Standard**): Dual floating sticks, 8-way D-pad, diamond face buttons, bumpers, and analog `L2`/`R2` triggers.
  - `RACING_WHEEL` (**Racing Wheel**): Interactive steering wheel + tall analog Throttle (`R2`) / Brake (`L2`) vertical slide pedals & shift paddles.
  - `ARCADE_FIGHTER` (**Arcade Fighter**): Oversized 8-way fight D-pad & 6-button arcade grid alongside analog `L2`/`R2` triggers.
- **Floating Thumbsticks:** Touch anywhere inside the left or right stick quadrant to dynamically anchor the stick origin under your thumb (toggleable back to fixed-center sticks in Settings).
- **Analog `L2`/`R2` Vertical Slide Triggers:** Slide vertically inside the `L2`/`R2` trigger bars (or tall Brake/Throttle pedals in `RACING_WHEEL`) for continuous `0%–100%` (`0–255`) analog trigger pressure.
- **6-Axis Gyroscope (`GyroMode`) + One-Tap Recenter:**
  - `OFF` (**Gyro Off**)
  - `TILT_STEER` (**Tilt Steer**): Maps device roll (via `TYPE_GAME_ROTATION_VECTOR` / `TYPE_ROTATION_VECTOR` with display-rotation remapping) to **Left Stick X**.
  - `GYRO_AIM` (**Gyro Aim**): Maps angular velocity (via `TYPE_GYROSCOPE`) to **Right Stick X/Y**.
  - Includes configurable sensitivity (`50%–200%`), an on-canvas **Gyro** mode cycle pill, and a **Recenter** pill to zero the tilt baseline instantaneously.
- **Physical Volume Key Shoulder Triggers:** Hardware **Volume Down** maps to **`L1` (`LB`)** and **Volume Up** maps to **`R1` (`RB`)** while playing (toggleable in Settings) for tactile physical bumper input.
- **Bidirectional Xbox 360 Rumble (`RumbleController`):** In `WIFI_XINPUT` mode, in-game XInput rumble motor events (`largeMotor` / `smallMotor`) stream back to your phone's vibrator in real time.
- **4 Hot-Swappable Controller Profiles (`ControllerProfile`):** `UNIVERSAL_XBOX`, `PLAYSTATION_STYLE`, `SWITCH_STYLE`, and `MOBILE_ARCADE` (SDP identities, button glyphs, and OLED accent palettes).

---

## Dual Wireless Architecture

```mermaid
flowchart LR
    MA["MainActivity (Settings & Pairing)"] -->|"Config / PrefsStore"| HGS["HidGamepadService (Foreground Service)"]
    GA["GamepadActivity (Instant-Launch Landscape)"] -->|"Touch + Gyro + Volume Keys"| GCV["GamepadCanvasView (Pro / Racing / Arcade)"]
    GCV -->|"GamepadState"| HGS
    HGS -->|"BLUETOOTH_HID (9-Byte Report)"| BHD["BluetoothHidDevice (Android Stack)"]
    HGS -->|"WIFI_XINPUT (20-Byte UDP :41892)"| WXT["WifiXInputTransport + WifiDiscoveryManager (:41891)"]
    WXT <-->|"DP Input / DR Rumble (6-Byte UDP)"| PCR["pc-receiver (DroidPad-XInput-Bridge-win64.exe + ViGEmBus)"]
    PCR -->|"Native Xbox 360 XInput + Motor Callbacks"| WIN["Windows Games / Steam / Game Pass"]
```

---

## Controller Profiles (`ControllerProfile`)

| Enum ID | Display Name | Spoofed BT Name | HID SDP Name / Provider | Face Buttons (S/E/W/N) | Bumpers / Triggers | Center Buttons |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UNIVERSAL_XBOX` | Universal Xbox | `Xbox Wireless Controller` | `Xbox Wireless Controller` (`Microsoft`) | `A` / `B` / `X` / `Y` | `LB` / `RB` / `LT` / `RT` | `View` / `Guide` / `Menu` |
| `PLAYSTATION_STYLE` | PlayStation Style | `DualSense Wireless Controller` | `Wireless Controller` (`Sony Interactive`) | `✕` / `○` / `□` / `△` | `L1` / `R1` / `L2` / `R2` | `Share` / `PS` / `Options` |
| `SWITCH_STYLE` | Switch Pro Style | `Pro Controller` | `Pro Controller` (`Nintendo`) | `B` / `A` / `Y` / `X` | `L` / `R` / `ZL` / `ZR` | `-` / `Home` / `+` |
| `MOBILE_ARCADE` | Mobile & Arcade | `DroidPad Controller` | `DroidPad Wireless Controller` (`DroidPad`) | `A` / `B` / `X` / `Y` | `L1` / `R1` / `L2` / `R2` | `Coin` / `Menu` / `Start` |

---

## Wire Protocols

### 1. Bluetooth Classic HID — 9-Byte Report (`HidDescriptors`)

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

### 2. Same-Wi-Fi XInput Bridge — UDP Protocol (`WifiXInputProtocol`)

- **LAN Discovery (UDP `41891`):** Phone sends `DROIDPAD_DISCOVER_V2`; PC receiver responds with `DROIDPAD_XINPUT_V2|<pc_name>|<udp_port>`.
- **Input Datagram (`20 bytes` little-endian, UDP `41892`):** Magic `DP`, version `2`, flags (`0` input, `1` keepalive, `2` disconnect), `uint32 seq`, `uint16 XUSB_GAMEPAD` buttons, `int16 lx/ly/rx/ry` (`-32767..32767`), `uint8 lt/rt` (`0..255`).
- **Rumble / Ack Datagram (`6 bytes` little-endian):** Magic `DR`, `uint8 largeMotor`, `uint8 smallMotor`, `uint16 seq`.

---

## Host Compatibility

| Host Platform | Support Status | Notes |
| :--- | :--- | :--- |
| **Windows 10 / 11 (PC & Laptops)** | **Supported (BT HID + Wi-Fi XInput)** | Use **Same-Wi-Fi XInput Bridge** (`DroidPad-XInput-Bridge-win64.exe` + `ViGEmBus`) for native Xbox 360 XInput + rumble in all games, or pair via **Bluetooth Classic HID** with Steam Input for zero-PC-software play. |
| **Linux (Ubuntu, Fedora, SteamOS / Arch)** | Supported (BT HID) | Native kernel `hid-generic` / `evdev` support over Bluetooth Classic; works out of the box with Steam, RetroArch, and SDL2 games. |
| **macOS** | Supported (BT HID) | Standard HID gamepad recognized over Bluetooth Classic by macOS Game Controller framework and emulators. |
| **Android TV / Secondary Android Device** | Supported (BT HID) | Pairs over Bluetooth Classic as a standard external gamepad. |
| **iOS / iPadOS** | Partial / Limited | Generic non-MFi Bluetooth HID gamepads have restricted support on iOS depending on app/OS version. |
| **Stock Physical PS4 / PS5 / Xbox / Switch Consoles** | **Not Supported Natively** | Stock consoles require proprietary vendor security handshakes or licensed chips that Android's public `BluetoothHidDevice` API does not provide. *(May work only via third-party USB receiver dongles such as Mayflash or 8BitDo adapters.)* |

---

## Quick Start Guides

### Option A: Same-Wi-Fi Xbox 360 XInput Bridge (Windows — Recommended for PC Games & Rumble)

1. **One-Time Windows Driver:** Install **ViGEmBus** (`winget install Nefarius.ViGEmBus` or from [ViGEmBus Releases](https://github.com/nefarius/ViGEmBus/releases)).
2. **Start PC Bridge:** Run `DroidPad-XInput-Bridge-win64.exe` (or double-click `pc-receiver/Run-DroidPad-XInput-Bridge.bat`) and allow UDP ports `41891` & `41892` on your Private Windows Firewall profile.
3. **Connect from DroidPad:** Ensure phone and PC are on the same Wi-Fi network, tap the top **Wireless HUD Pill** (or open Settings), select **Same-Wi-Fi XInput Bridge**, and tap your discovered PC (or enter its IP/port).
4. **Play:** Games immediately detect a native Xbox 360 controller with dual-motor rumble.

### Option B: Zero-Software Bluetooth Classic HID (Windows / Linux / macOS / Android TV)

1. **Install & Grant Permissions:** Open **DroidPad** and grant Bluetooth permissions (and Notifications on Android 13+).
2. **Select Profile & Transport:** Choose **Bluetooth Classic HID** and pick **Universal Xbox** (or your preferred `ControllerProfile`).
3. **Make Discoverable & Pair:** Tap **Discoverable** on the phone, then add the controller in your PC's Bluetooth settings (e.g., `Xbox Wireless Controller` when **Spoof Controller Name** is enabled; if Windows cached an older phone name, remove the old pairing and re-pair).
4. **Steam Input Tip:** In Steam, enable **Generic Gamepad Configuration Support** (or Steam Input) under **Settings → Controller** for automatic XInput prompts.

---

## Permissions Explained

| Permission | Scope | Why It Is Requested |
| :--- | :--- | :--- |
| `BLUETOOTH` / `BLUETOOTH_ADMIN` | Android 9–11 (`maxSdkVersion="30"`) | Legacy Bluetooth adapter & discoverability control. |
| `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_SCAN` | Android 12+ (`neverForLocation`) | Registering the HID SDP profile, connecting to paired hosts, and advertising discoverability—**no location permission required**. |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` | All supported versions | Same-Wi-Fi XInput UDP transport and LAN host discovery (`41891`/`41892`) without location permissions. |
| `POST_NOTIFICATIONS` | Android 13+ | Displays the persistent foreground service notification with a quick **Disconnect** action. |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Android 9+ / 14+ | Keeps the Bluetooth HID / Wi-Fi XInput link alive while playing or briefly switching apps. |
| `VIBRATE` | All supported versions | Tactile UI haptics and bidirectional Xbox 360 rumble motor feedback. |

---

## Build & Test From Source

### Prerequisites

- **Android App:** JDK 17, Android SDK 34 (`compileSdk = 34`, `buildToolsVersion = "34.0.0"`)
- **PC Receiver (`pc-receiver/`):** Python 3.12+ (plus `ViGEmBus` on Windows for live XInput output; offline `pytest` suite requires no drivers)

### Run Android Tests & Build APKs

```bash
git clone https://github.com/ismeetpandey/droidpad-bluetooth-gamepad.git
cd droidpad-bluetooth-gamepad
./gradlew testDebugUnitTest assembleDebug
```

On Windows PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
```

### Run PC Receiver Tests & Build Windows Executable

```powershell
pip install -r pc-receiver/requirements-dev.txt
pytest pc-receiver/tests -v
```

To package the standalone Windows `.exe` locally:

```powershell
pip install -r pc-receiver/requirements.txt -r pc-receiver/requirements-dev.txt
pyinstaller --onefile --console --collect-all vgamepad --name DroidPad-XInput-Bridge-win64 --paths pc-receiver pc-receiver/receiver.py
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
