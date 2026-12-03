# Contributing to DroidPad (v2.0)

Thanks for helping improve **DroidPad**! Contributions, bug reports, HID/XInput protocol tests, and device-compatibility feedback are all welcome.

## Development Environment

### Android App
- **JDK:** 17 (Temurin or equivalent)
- **Android SDK:** `compileSdk = 34`, `buildToolsVersion = "34.0.0"`, `minSdk = 28` (Android 9.0, required for `BluetoothHidDevice`), `targetSdk = 34`
- **Build System:** Gradle 8.9 (`./gradlew` / `.\gradlew.bat`) with Android Gradle Plugin `8.5.2` and Kotlin `1.9.20`
- **Dependencies:** Minimal footprint (`androidx.core:core-ktx:1.5.0` and `junit:junit:4.13.2`)

### PC XInput Receiver (`pc-receiver/`)
- **Python:** 3.12+
- **Runtime Dependencies:** `pc-receiver/requirements.txt` (`vgamepad>=0.1.0` + Windows `ViGEmBus` driver for live Xbox 360 emulation)
- **Test / Build Dependencies:** `pc-receiver/requirements-dev.txt` (`pytest>=8.0.0`, `pyinstaller>=6.0.0`)

## Test-Driven Development (TDD) Rule

### 1. Android Protocol & State Layers
All changes inside the pure-Kotlin protocol and state layers (`app/src/main/java/com/ismeetpandey/droidpad/hid/`, `app/src/main/java/com/ismeetpandey/droidpad/bluetooth/`, and `app/src/main/java/com/ismeetpandey/droidpad/wifi/`) **must** follow Red-Green-Refactor TDD:

1. Write or update a JUnit unit test in `app/src/test/java/com/ismeetpandey/droidpad/` (`hid/`, `bluetooth/`, or `wifi/`) first.
2. Run the test suite and confirm the new test fails before editing production code.
3. Implement the minimal fix or feature to make all tests pass.
4. Keep `hid/`, `HidStateMachine`, and `WifiXInputStateMachine` free of Android framework dependencies so protocol math, byte packing, gyro math, and connection state transitions remain fast to verify on the JVM.

### 2. PC Receiver (`pc-receiver/`) Python TDD
All changes to the Same-Wi-Fi Xbox 360 XInput Bridge (`pc-receiver/protocol.py` and `pc-receiver/receiver.py`) **must** also follow Red-Green-Refactor TDD:

1. Write or update a `pytest` unit test in `pc-receiver/tests/` (`test_protocol.py` or `test_receiver.py`) first.
2. Run `pytest pc-receiver/tests -v` and confirm the new test fails before editing production code.
3. Implement the minimal fix or feature and verify all tests pass completely offline using `FakeXInputBackend` (no `ViGEmBus` or `vgamepad` required to run tests on Linux, macOS, or Windows).

## Hardware-Honesty Guideline

DroidPad's Bluetooth mode is a **standard Bluetooth Classic HID Gamepad** built on Android's public `BluetoothHidDevice` API, and its Wi-Fi mode bridges UDP packets to Windows `ViGEmBus` (`XInput`). When updating documentation, profiles, or compatibility claims:

- **Never** claim native wireless pairing with stock physical **PS4, PS5, Xbox One / Series X|S, or Nintendo Switch** consoles unless a third-party USB Bluetooth adapter (e.g., Mayflash, 8BitDo) is involved. Those consoles enforce proprietary security handshakes, vendor IDs, or non-standard protocols that Android's public `BluetoothHidDevice` SDP/HID stack does not replicate.
- **Never** hardcode keystore passwords, `.jks` files, `keystore.properties`, or `local.properties` into commits.
- Only claim compatibility or performance numbers that have been directly verified.

## Local Verification Before Opening a PR

Run both the Android unit tests/debug APK build and the PC Receiver Python tests locally before pushing:

```bash
./gradlew testDebugUnitTest assembleDebug
pytest pc-receiver/tests -v
```

On Windows PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
pytest pc-receiver/tests -v
```

All Android unit tests, Python `pytest` tests, and the debug APK build must pass with exit code `0`.

## Pull Request Checklist

- [ ] Added or updated JVM unit tests for any `hid/`, `bluetooth/`, or `wifi/` logic changes.
- [ ] Added or updated `pytest` tests in `pc-receiver/tests/` for any `pc-receiver/` changes.
- [ ] `./gradlew testDebugUnitTest assembleDebug` and `pytest pc-receiver/tests -v` pass cleanly.
- [ ] No secrets, keystores, `keystore.properties`, or `local.properties` files included in the diff.
- [ ] Documentation and compatibility notes stay strictly accurate about Bluetooth HID and Wi-Fi XInput capabilities.
