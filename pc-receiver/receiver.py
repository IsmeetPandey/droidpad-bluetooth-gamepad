from __future__ import annotations

import argparse
import socket
import threading
import time
from typing import Callable, Optional, Protocol, Tuple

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
    """Receives DroidPad UDP input datagrams, drives an XInput backend, and returns rumble/acks."""

    def __init__(
        self,
        backend: XInputBackend,
        pc_name: Optional[str] = None,
        data_port: int = DEFAULT_DATA_PORT,
        discovery_port: int = DISCOVERY_PORT,
        timeout_sec: float = 3.0,
        send_udp: Optional[Callable[[bytes, Address], None]] = None,
    ) -> None:
        self.backend = backend
        self.pc_name = pc_name or socket.gethostname() or "DroidPad-PC"
        self.data_port = data_port
        self.discovery_port = discovery_port
        self.timeout_sec = timeout_sec

        self._lock = threading.Lock()
        self._client_addr: Optional[Address] = None
        self._last_seq: Optional[int] = None
        self._last_seen: float = 0.0
        self._large_motor: int = 0
        self._small_motor: int = 0
        self._ack_seq: int = 0
        self._running = False

        self._data_sock: Optional[socket.socket] = None
        self._disc_sock: Optional[socket.socket] = None
        self._send_udp_override = send_udp

        self.backend.set_rumble_callback(self._on_rumble_from_backend)

    def _emit_udp(self, payload: bytes, addr: Address) -> None:
        if self._send_udp_override is not None:
            self._send_udp_override(payload, addr)
            return
        if self._data_sock is not None:
            try:
                self._data_sock.sendto(payload, addr)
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
            if self._client_addr != addr:
                self._client_addr = addr
                self._last_seq = None

            if not self._is_newer_seq(pkt.seq, self._last_seq):
                return

            self._last_seq = pkt.seq
            self._last_seen = ts

            if pkt.flags == FLAG_DISCONNECT:
                self._client_addr = None
                self._last_seq = None
                self._large_motor = 0
                self._small_motor = 0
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
            self.backend.reset()
        elif should_apply:
            self.backend.apply_input(pkt)

        if send_ack:
            self._emit_udp(ack_payload, addr)

    def check_timeout(self, now: Optional[float] = None) -> None:
        ts = time.monotonic() if now is None else now
        should_reset = False
        with self._lock:
            if self._client_addr is not None and (ts - self._last_seen) > self.timeout_sec:
                self._client_addr = None
                self._last_seq = None
                self._large_motor = 0
                self._small_motor = 0
                should_reset = True
        if should_reset:
            self.backend.reset()

    def serve_forever(self) -> None:
        try:
            self._data_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self._data_sock.bind(("0.0.0.0", self.data_port))
            self._data_sock.settimeout(0.25)

            self._disc_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self._disc_sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            self._disc_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self._disc_sock.bind(("0.0.0.0", self.discovery_port))
            self._disc_sock.settimeout(0.5)

            self._running = True
            disc_thread = threading.Thread(target=self._discovery_loop, daemon=True)
            disc_thread.start()

            print(f"[DroidPad XInput Bridge] Ready as '{self.pc_name}' on UDP :{self.data_port} (discovery :{self.discovery_port})")
            while self._running:
                try:
                    data, addr = self._data_sock.recvfrom(256)
                    self.process_data_datagram(data, addr)
                except socket.timeout:
                    pass
                self.check_timeout()
        finally:
            self.stop()

    def _discovery_loop(self) -> None:
        beacon = build_beacon_payload(self.pc_name, self.data_port)
        last_bcast = 0.0
        while self._running and self._disc_sock is not None:
            now = time.monotonic()
            if now - last_bcast >= 1.5:
                try:
                    self._disc_sock.sendto(beacon, ("255.255.255.255", self.discovery_port))
                except OSError:
                    pass
                last_bcast = now
            try:
                data, addr = self._disc_sock.recvfrom(256)
                if data.strip() == DISCOVER_PROBE:
                    self._disc_sock.sendto(beacon, addr)
            except socket.timeout:
                pass
            except OSError:
                break

    def stop(self) -> None:
        self._running = False
        for sock in (self._data_sock, self._disc_sock):
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass
        self._data_sock = None
        self._disc_sock = None
        self.backend.close()


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="DroidPad v2.0 Same-Wi-Fi Xbox 360 XInput Bridge")
    parser.add_argument("--port", type=int, default=DEFAULT_DATA_PORT, help="UDP data port (default 41892)")
    parser.add_argument("--discovery-port", type=int, default=DISCOVERY_PORT, help="UDP discovery port (default 41891)")
    parser.add_argument("--name", type=str, default=None, help="PC display name advertised on LAN")
    parser.add_argument("--timeout", type=float, default=3.0, help="Disconnect idle timeout in seconds")
    args = parser.parse_args(argv)

    backend = ViGEmXInputBackend()
    receiver = DroidPadReceiver(
        backend=backend,
        pc_name=args.name,
        data_port=args.port,
        discovery_port=args.discovery_port,
        timeout_sec=args.timeout,
    )
    try:
        receiver.serve_forever()
    except KeyboardInterrupt:
        print("\n[DroidPad XInput Bridge] Stopping…")
        receiver.stop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
