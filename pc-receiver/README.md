# DroidPad v2.0 Windows Same-Wi-Fi XInput Bridge (`pc-receiver`)

Bridges low-latency UDP controller packets from the **DroidPad v2.0** Android app over your local Wi-Fi network into a native **Xbox 360 (XInput)** virtual controller on Windows, with bidirectional rumble feedback.

---

## 1. Prerequisites

1. **Install the ViGEmBus virtual controller driver** (required once per Windows PC):
   - Via `winget`:
     ```powershell
     winget install Nefarius.ViGEmBus
     ```
   - Or download the latest installer from:
     <https://github.com/nefarius/ViGEmBus/releases>
2. **Windows Firewall**:
   - Allow inbound/outbound **UDP** traffic on ports **`41891`** (LAN auto-discovery) and **`41892`** (controller input & rumble packets) on your **Private** network profile.

---

## 2. Running the Bridge

### Option A: Standalone Executable (`DroidPad-XInput-Bridge-win64.exe`)

1. Download `DroidPad-XInput-Bridge-win64.exe` from the GitHub Release (or place it in `pc-receiver/`).
2. Double-click `Run-DroidPad-XInput-Bridge.bat` or run `DroidPad-XInput-Bridge-win64.exe` directly.

### Option B: Run from Python Source

1. Install runtime dependencies:
   ```powershell
   pip install -r pc-receiver/requirements.txt
   ```
2. Start the receiver:
   ```powershell
   python pc-receiver/receiver.py
   ```
   Or double-click `pc-receiver/Run-DroidPad-XInput-Bridge.bat`.

Optional CLI flags:
```powershell
python pc-receiver/receiver.py --port 41892 --discovery-port 41891 --name "LivingRoom-PC" --timeout 3.0
```

---

## 3. Running Offline Unit Tests

The `pytest` suite uses `FakeXInputBackend` and runs completely offline without `ViGEmBus` or `vgamepad`:

```powershell
pip install -r pc-receiver/requirements-dev.txt
pytest pc-receiver/tests -v
```
