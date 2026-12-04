from __future__ import annotations

import argparse
import ipaddress
import re
import socket
import subprocess
import sys
import threading
import time
from typing import Callable, Optional, Protocol, Tuple

from bt_xinput_bridge import WinmmBluetoothBridge, WinmmDeviceCaps
from desktop_nav import DesktopNavigator
from protocol import (
    DEFAULT_DATA_PORT,
    DISCOVER_PROBE,
    DISCOVERY_PORT,
    FLAG_DISCONNECT,
    FLAG_INPUT,
    FLAG_KEEPALIVE,
    InputPacket,
    build_beacon_payload,
    encode_rumble_packet,
    parse_input_packet,
)

Address = Tuple[str, int]


def discover_local_ipv4_and_broadcasts() -> Tuple[list[str], list[str]]:
    """Return (local_ipv4_addresses, broadcast_targets) using stdlib network introspection."""
    local_ips: list[str] = []
    seen_ips: set[str] = set()
    broadcasts: list[str] = []
    seen_bcasts: set[str] = set()

    def _add_ip(ip_str: str) -> None:
        try:
            ip_obj = ipaddress.IPv4Address(ip_str.strip())
        except ValueError:
            return
        if ip_obj.is_loopback or ip_obj.is_unspecified or ip_obj.is_link_local or ip_obj.is_multicast:
            return
        text = str(ip_obj)
        if text not in seen_ips:
            seen_ips.add(text)
            local_ips.append(text)

    def _add_bcast(addr_str: str) -> None:
        try:
            ip_obj = ipaddress.IPv4Address(addr_str.strip())
        except ValueError:
            return
        text = str(ip_obj)
        if text not in seen_bcasts:
            seen_bcasts.add(text)
            broadcasts.append(text)

    # 1. UDP route probe (no packets transmitted)
    for probe_target in (("8.8.8.8", 80), ("192.168.1.1", 80), ("10.0.0.1", 80)):
        sock: Optional[socket.socket] = None
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.connect(probe_target)
            _add_ip(sock.getsockname()[0])
        except OSError:
            pass
        finally:
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass

    # 2. Hostname resolution
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            if info and len(info) >= 5 and info[4]:
                _add_ip(info[4][0])
    except OSError:
        pass

    # 3. Windows ipconfig subnet mask parsing for accurate directed broadcasts
    ips_with_exact_mask: set[str] = set()
    if sys.platform.startswith("win"):
        try:
            proc = subprocess.run(
                ["ipconfig"],
                capture_output=True,
                text=True,
                timeout=2,
                check=False,
            )
            current_ip: Optional[str] = None
            for line in proc.stdout.splitlines():
                ip_match = re.search(r"IPv4[^:]*:\s*([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)", line)
                if ip_match:
                    current_ip = ip_match.group(1)
                    _add_ip(current_ip)
                    continue
                mask_match = re.search(r"Subnet Mask[^:]*:\s*([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)", line)
                if mask_match and current_ip:
                    mask_str = mask_match.group(1)
                    try:
                        net = ipaddress.IPv4Network(f"{current_ip}/{mask_str}", strict=False)
                        if not net.network_address.is_loopback and not net.network_address.is_link_local:
                            _add_bcast(str(net.broadcast_address))
                            ips_with_exact_mask.add(current_ip)
                    except ValueError:
                        pass
                    current_ip = None
        except (OSError, subprocess.SubprocessError):
            pass

    # 4. Fallback /24 directed broadcasts for any remaining local IPv4s
    for ip_str in local_ips:
        if ip_str in ips_with_exact_mask:
            continue
        try:
            net = ipaddress.IPv4Network(f"{ip_str}/24", strict=False)
            _add_bcast(str(net.broadcast_address))
        except ValueError:
            pass

    _add_bcast("255.255.255.255")
    return local_ips, broadcasts


class XInputBackend(Protocol):
    def set_rumble_callback(self, cb: Callable[[int, int], None]) -> None: ...
    def apply_input(self, packet: InputPacket) -> None: ...
    def reset(self) -> None: ...
    def close(self) -> None: ...


class ViGEmXInputBackend:
    """Virtual Xbox 360 backend powered by ViGEmBus + vgamepad (Windows)."""

    def __init__(self) -> None:
        try:
            import vgamepad as vg  # type: ignore
        except ImportError as exc:
            raise RuntimeError(
                "Missing 'vgamepad' dependency. Run: pip install -r pc-receiver/requirements.txt. "
                "Also ensure ViGEmBus is installed via 'winget install Nefarius.ViGEmBus' "
                "or from https://github.com/nefarius/ViGEmBus/releases."
            ) from exc

        try:
            self._vg = vg
            self._pad = vg.VX360Gamepad()
        except Exception as exc:
            raise RuntimeError(
                "Failed to initialize ViGEmBus virtual Xbox 360 controller. "
                "Install ViGEmBus via 'winget install Nefarius.ViGEmBus' "
                "or from https://github.com/nefarius/ViGEmBus/releases and retry."
            ) from exc

        self._rumble_cb: Optional[Callable[[int, int], None]] = None

        def _on_notification(client, target, large_motor, small_motor, led_number, user_data):
            if self._rumble_cb is not None:
                self._rumble_cb(int(large_motor), int(small_motor))

        self._notification_ref = _on_notification
        self._pad.register_notification(callback_function=_on_notification)

    def set_rumble_callback(self, cb: Callable[[int, int], None]) -> None:
        self._rumble_cb = cb

    def apply_input(self, packet: InputPacket) -> None:
        report = self._pad.report
        report.wButtons = packet.buttons
        report.bLeftTrigger = packet.lt
        report.bRightTrigger = packet.rt
        report.sThumbLX = packet.lx
        report.sThumbLY = packet.ly
        report.sThumbRX = packet.rx
        report.sThumbRY = packet.ry
        self._pad.update()

    def reset(self) -> None:
        self._pad.reset()
        self._pad.update()

    def close(self) -> None:
        try:
            self.reset()
        finally:
            try:
                self._pad.unregister_notification()
            except Exception:
                pass


class DroidPadReceiver:
    """Receives DroidPad UDP input datagrams and optional Bluetooth HID frames, drives XInput + Desktop Nav."""

    def __init__(
        self,
        backend: XInputBackend,
        pc_name: Optional[str] = None,
        data_port: int = DEFAULT_DATA_PORT,
        discovery_port: int = DISCOVERY_PORT,
        timeout_sec: float = 3.0,
        send_udp: Optional[Callable[[bytes, Address], None]] = None,
        bind_host: str = "0.0.0.0",
        desktop_nav: Optional[DesktopNavigator] = None,
        enable_bt_bridge: bool = False,
    ) -> None:
        self.backend = backend
        self.pc_name = pc_name or socket.gethostname() or "DroidPad-PC"
        self.data_port = data_port
        self.discovery_port = discovery_port
        self.timeout_sec = timeout_sec
        self.bind_host = bind_host
        self.enable_bt_bridge = enable_bt_bridge

        self._lock = threading.Lock()
        self._backend_lock = threading.Lock()
        self.desktop_nav = desktop_nav or DesktopNavigator(on_mode_changed=self._on_desktop_nav_mode_changed)
        self._bt_bridge: Optional[WinmmBluetoothBridge] = None
        self._active_source: str = "none"
        self._backend_is_neutral: bool = True
        self._client_addr: Optional[Address] = None
        self._last_seq: Optional[int] = None
        self._last_seen: float = 0.0
        self._last_disconnected_addr: Optional[Address] = None
        self._last_disconnected_at: float = -1e9
        self._large_motor: int = 0
        self._small_motor: int = 0
        self._ack_seq: int = 0
        self._running = False
        self._ready_event = threading.Event()
        self._broadcast_targets: list[str] = ["255.255.255.255"]

        self._data_sock: Optional[socket.socket] = None
        self._disc_sock: Optional[socket.socket] = None
        self._send_udp_override = send_udp

        self.backend.set_rumble_callback(self._on_rumble_from_backend)

    def wait_ready(self, timeout: float = 5.0) -> bool:
        return self._ready_event.wait(timeout=timeout)

    def _emit_udp(self, payload: bytes, addr: Address) -> None:
        if self._send_udp_override is not None:
            self._send_udp_override(payload, addr)
            return
        sock = self._data_sock
        if sock is not None:
            try:
                sock.sendto(payload, addr)
            except OSError:
                pass

    def _on_rumble_from_backend(self, large_motor: int, small_motor: int) -> None:
        with self._lock:
            self._large_motor = max(0, min(255, int(large_motor)))
            self._small_motor = max(0, min(255, int(small_motor)))
            addr = self._client_addr
            if addr is None:
                return
            self._ack_seq = (self._ack_seq + 1) & 0xFFFF
            payload = encode_rumble_packet(self._large_motor, self._small_motor, self._ack_seq)
        self._emit_udp(payload, addr)

    @staticmethod
    def _on_desktop_nav_mode_changed(enabled: bool) -> None:
        mode = (
            "YouTube / Desktop Navigation (Arrows, Space=Play/Pause, F=Fullscreen, Esc=Back, Enter=Select)"
            if enabled
            else "Xbox 360 Gamepad Mode"
        )
        print(f"[DroidPad Bridge] Mode switched -> {mode}")

    @staticmethod
    def _on_bt_connected(caps: WinmmDeviceCaps) -> None:
        print(
            f"[DroidPad BT Bridge] Attached Bluetooth HID device #{caps.joy_id}: "
            f"'{caps.name}' (VID=0x{caps.mid:04X}, PID=0x{caps.pid:04X}) -> Xbox 360 XInput"
        )

    def _reset_output_locked(self, force: bool = False) -> None:
        # Caller holds self._backend_lock
        self.desktop_nav.reset()
        if force or not self._backend_is_neutral:
            self.backend.reset()
            self._backend_is_neutral = True

    def _dispatch_input_packet(self, pkt: InputPacket) -> None:
        # Caller holds self._backend_lock
        if self.desktop_nav.process_packet(pkt):
            if not self._backend_is_neutral:
                self.backend.reset()
                self._backend_is_neutral = True
        else:
            self.backend.apply_input(pkt)
            self._backend_is_neutral = False

    def apply_external_packet(self, pkt: InputPacket) -> None:
        """Apply an input packet sourced from the local Bluetooth DirectInput bridge."""
        with self._lock:
            if self._active_source == "wifi":
                return
            self._active_source = "bt"
        with self._backend_lock:
            with self._lock:
                if self._active_source != "bt":
                    return
            self._dispatch_input_packet(pkt)

    def on_external_disconnect(self) -> None:
        """Reset output state when the bridged Bluetooth DirectInput controller disconnects."""
        with self._lock:
            if self._active_source != "bt":
                return
            self._active_source = "none"
        with self._backend_lock:
            self._reset_output_locked(force=True)
        print("[DroidPad BT Bridge] Bluetooth controller disconnected -> Xbox 360 reset to neutral.")

    @staticmethod
    def _is_newer_seq(seq: int, last_seq: Optional[int]) -> bool:
        if last_seq is None:
            return True
        delta = (seq - last_seq) & 0xFFFFFFFF
        return 0 < delta < 0x80000000

    def process_data_datagram(self, data: bytes, addr: Address, now: Optional[float] = None) -> None:
        pkt = parse_input_packet(data)
        if pkt is None:
            return
        ts = time.monotonic() if now is None else now

        send_ack = False
        ack_payload = b""
        should_apply = False
        should_reset = False

        with self._lock:
            if self._client_addr is None:
                # Ignore delayed high-seq packets from a just-disconnected peer so no ghost session resurrects
                if (
                    self._last_disconnected_addr == addr
                    and (ts - self._last_disconnected_at) < 1.0
                    and pkt.seq > 4
                ):
                    return
                self._client_addr = addr
                self._last_seq = None
                self._active_source = "wifi"
            elif self._client_addr != addr:
                # Reject active session hijack from another IP until current client times out/disconnects
                if (ts - self._last_seen) <= self.timeout_sec:
                    return
                self._client_addr = addr
                self._last_seq = None
                self._active_source = "wifi"
            elif self._last_seq is not None and self._last_seq > 8 and 1 <= pkt.seq <= 4:
                # Same client cleanly restarted its sequence counter
                self._last_seq = None

            if not self._is_newer_seq(pkt.seq, self._last_seq):
                return

            self._last_seq = pkt.seq
            self._last_seen = ts
            self._active_source = "wifi"

            if pkt.flags == FLAG_DISCONNECT:
                self._last_disconnected_addr = addr
                self._last_disconnected_at = ts
                self._client_addr = None
                self._last_seq = None
                self._large_motor = 0
                self._small_motor = 0
                self._active_source = "none"
                should_reset = True
            elif pkt.flags == FLAG_INPUT:
                should_apply = True
                send_ack = True
            elif pkt.flags == FLAG_KEEPALIVE:
                send_ack = True

            if send_ack:
                self._ack_seq = (self._ack_seq + 1) & 0xFFFF
                ack_payload = encode_rumble_packet(self._large_motor, self._small_motor, self._ack_seq)

        if should_reset:
            with self._backend_lock:
                self._reset_output_locked(force=True)
        elif should_apply:
            with self._backend_lock:
                self._dispatch_input_packet(pkt)

        if send_ack:
            self._emit_udp(ack_payload, addr)

    def check_timeout(self, now: Optional[float] = None) -> None:
        ts = time.monotonic() if now is None else now
        should_reset = False
        with self._lock:
            if self._client_addr is not None and (ts - self._last_seen) > self.timeout_sec:
                self._last_disconnected_addr = self._client_addr
                self._last_disconnected_at = ts
                self._client_addr = None
                self._last_seq = None
                self._large_motor = 0
                self._small_motor = 0
                if self._active_source == "wifi":
                    self._active_source = "none"
                    should_reset = True
        if should_reset:
            with self._backend_lock:
                self._reset_output_locked(force=True)

    def serve_forever(self) -> None:
        try:
            self._data_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self._data_sock.bind((self.bind_host, self.data_port))
            self._data_sock.settimeout(0.25)

            self._disc_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self._disc_sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            self._disc_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self._disc_sock.bind((self.bind_host, self.discovery_port))
            self._disc_sock.settimeout(0.5)

            if hasattr(self._data_sock, "getsockname"):
                self.data_port = self._data_sock.getsockname()[1]
            if hasattr(self._disc_sock, "getsockname"):
                self.discovery_port = self._disc_sock.getsockname()[1]

            local_ips, broadcast_targets = discover_local_ipv4_and_broadcasts()
            self._broadcast_targets = broadcast_targets

            self._running = True
            self._ready_event.set()
            disc_thread = threading.Thread(target=self._discovery_loop, daemon=True)
            disc_thread.start()

            if self.enable_bt_bridge:
                self._bt_bridge = WinmmBluetoothBridge(
                    on_packet=self.apply_external_packet,
                    on_disconnect=self.on_external_disconnect,
                    on_connected=self._on_bt_connected,
                )
                self._bt_bridge.start()

            ips_label = ", ".join(local_ips) if local_ips else "unknown"
            print(f"[DroidPad XInput Bridge] Ready as '{self.pc_name}' on UDP :{self.data_port} (discovery :{self.discovery_port})")
            print(f"[DroidPad XInput Bridge] Local PC LAN IPv4: {ips_label}")
            if self.enable_bt_bridge:
                print("[DroidPad BT Bridge] Watching Bluetooth HID gamepads -> auto Xbox 360 XInput (zero Wi-Fi needed)")
            print("[DroidPad Bridge] Tip: Press Select + Start together anytime to toggle YouTube / Desktop Navigation Mode")
            while self._running:
                try:
                    data, addr = self._data_sock.recvfrom(256)
                    self.process_data_datagram(data, addr)
                except socket.timeout:
                    pass
                except OSError:
                    if not self._running:
                        break
                    raise
                self.check_timeout()
        finally:
            self.stop()

    def _discovery_loop(self) -> None:
        beacon = build_beacon_payload(self.pc_name, self.data_port)
        last_bcast = 0.0
        while self._running:
            sock = self._disc_sock
            if sock is None:
                break
            now = time.monotonic()
            if now - last_bcast >= 1.5:
                for target_ip in self._broadcast_targets:
                    try:
                        sock.sendto(beacon, (target_ip, self.discovery_port))
                    except OSError:
                        pass
                last_bcast = now
            try:
                data, addr = sock.recvfrom(256)
                if data.strip() == DISCOVER_PROBE:
                    sock.sendto(beacon, addr)
            except socket.timeout:
                pass
            except OSError:
                break

    def stop(self) -> None:
        self._running = False
        self._ready_event.clear()
        if self._bt_bridge is not None:
            self._bt_bridge.stop()
            self._bt_bridge = None
        with self._backend_lock:
            self.desktop_nav.reset()
            self.backend.close()
            self._backend_is_neutral = True
        with self._lock:
            self._active_source = "none"
            self._client_addr = None
            self._last_seq = None
        for sock in (self._data_sock, self._disc_sock):
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass
        self._data_sock = None
        self._disc_sock = None


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="DroidPad Universal Bluetooth + Same-Wi-Fi Xbox 360 XInput Bridge")
    parser.add_argument("--port", type=int, default=DEFAULT_DATA_PORT, help="UDP data port (default 41892)")
    parser.add_argument("--discovery-port", type=int, default=DISCOVERY_PORT, help="UDP discovery port (default 41891)")
    parser.add_argument("--name", type=str, default=None, help="PC display name advertised on LAN")
    parser.add_argument("--timeout", type=float, default=3.0, help="Disconnect idle timeout in seconds")
    parser.add_argument("--desktop-nav", action="store_true", help="Start with YouTube / Desktop keyboard mode enabled")
    parser.add_argument("--no-bt-bridge", action="store_true", help="Disable automatic Bluetooth DirectInput -> XInput bridge")
    args = parser.parse_args(argv)

    backend = ViGEmXInputBackend()
    nav = DesktopNavigator(
        initially_enabled=args.desktop_nav,
        on_mode_changed=DroidPadReceiver._on_desktop_nav_mode_changed,
    )
    receiver = DroidPadReceiver(
        backend=backend,
        pc_name=args.name,
        data_port=args.port,
        discovery_port=args.discovery_port,
        timeout_sec=args.timeout,
        desktop_nav=nav,
        enable_bt_bridge=not args.no_bt_bridge,
    )
    try:
        receiver.serve_forever()
    except KeyboardInterrupt:
        print("\n[DroidPad XInput Bridge] Stopping…")
        receiver.stop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
