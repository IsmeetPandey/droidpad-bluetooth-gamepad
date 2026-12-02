# Contributing to DroidPad HID

Thanks for helping improve **DroidPad HID**! Contributions, bug reports, HID descriptor tests, and device-compatibility feedback are all welcome.

## Development Environment

- **JDK:** 17 (Temurin or equivalent)
- **Android SDK:** `compileSdk = 34`, `buildToolsVersion = "34.0.0"`, `minSdk = 28` (Android 9.0, required for `BluetoothHidDevice`), `targetSdk = 34`
- **Build System:** Gradle 8.9 (`./gradlew` / `.\gradlew.bat`) with Android Gradle Plugin `8.5.2` and Kotlin `1.9.20`
- **Dependencies:** Minimal footprint (`androidx.core:core-ktx:1.5.0` and `junit:junit:4.13.2`)

## Test-Driven Development (TDD) Rule

All changes inside the pure-Kotlin protocol and state layers (`app/src/main/java/com/ismeetpandey/droidpad/hid/` and `app/src/main/java/com/ismeetpandey/droidpad/bluetooth/`) **must** follow Red-Green-Refactor TDD:

1. Write or update a JUnit unit test in `app/src/test/java/com/ismeetpandey/droidpad/hid/` or `bluetooth/` first.
2. Run the test suite and confirm the new test fails before editing production code.
3. Implement the minimal fix or feature to make all tests pass.
4. Keep `hid/` and `HidStateMachine` free of Android framework dependencies so protocol math, byte packing, and connection state transitions remain fast to verify on the JVM.

## Hardware-Honesty Guideline

DroidPad HID is a **standard Bluetooth Classic HID Gamepad** built on Android's public `BluetoothHidDevice` API. When updating documentation, profiles, or compatibility claims:

- **Never** claim native wireless pairing with stock physical **PS4, PS5, Xbox One / Series X|S, or Nintendo Switch** consoles unless a third-party USB Bluetooth adapter (e.g., Mayflash, 8BitDo) is involved. Those consoles enforce proprietary security handshakes, vendor IDs, or non-standard protocols that Android's public `BluetoothHidDevice` SDP/HID stack does not replicate.
- **Never** hardcode keystore passwords, `.jks` files, `keystore.properties`, or `local.properties` into commits.
- Only claim compatibility or performance numbers that have been directly verified.

## Local Verification Before Opening a PR

Run the unit tests and debug APK build locally before pushing:

```bash
./gradlew testDebugUnitTest assembleDebug
```

On Windows PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
```

All unit tests and the debug build must pass with exit code `0`.

## Pull Request Checklist

- [ ] Added or updated JVM unit tests for any `hid/` or `bluetooth/` logic changes.
- [ ] `./gradlew testDebugUnitTest assembleDebug` passes cleanly.
- [ ] No secrets, keystores, or `local.properties` files included in the diff.
- [ ] Documentation and compatibility notes stay strictly accurate about Bluetooth HID capabilities.
