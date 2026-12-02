import socket
import struct
from pathlib import Path
import sys

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import receiver as receiver_mod
from protocol import FLAG_DISCONNECT, FLAG_INPUT, FLAG_KEEPALIVE, PACKET_VERSION
from receiver import DroidPadReceiver, ViGEmXInputBackend


class FakeXInputBackend:
    def __init__(self):
        self.applied = []
        self.resets = 0
        self.closed = False
        self.rumble_cb = None

    def set_rumble_callback(self, cb):
        self.rumble_cb = cb

    def apply_input(self, packet):
        self.applied.append(packet)

    def reset(self):
        self.resets += 1

    def close(self):
        self.closed = True


def make_dp(seq: int, flags: int = FLAG_INPUT, buttons: int = 0x1000, lx: int = 1234) -> bytes:
    return struct.pack(
        "<2sBBIHhhhhBB",
        b"DP",
        PACKET_VERSION,
        flags,
        seq,
        buttons,
        lx,
        0,
        0,
        0,
        0,
        0,
    )


def test_receiver_enforces_monotonic_seq_and_sends_ack():
    backend = FakeXInputBackend()
    sent = []
    rx = DroidPadReceiver(
        backend=backend,
        pc_name="TEST-PC",
        data_port=0,
        discovery_port=0,
        timeout_sec=2.0,
        send_udp=lambda payload, addr: sent.append((payload, addr)),
    )

    phone_addr = ("192.168.1.50", 51000)
    rx.process_data_datagram(make_dp(seq=10, buttons=0x1000), phone_addr, now=100.0)
    assert len(backend.applied) == 1
    assert len(sent) == 1
    assert sent[-1][0][:2] == b"DR"
    assert sent[-1][1] == phone_addr

    # Stale out-of-order seq=9 must be ignored
    rx.process_data_datagram(make_dp(seq=9, buttons=0x2000), phone_addr, now=100.1)
    assert len(backend.applied) == 1

    # Newer seq=11 accepted
    rx.process_data_datagram(make_dp(seq=11, buttons=0x2000), phone_addr, now=100.2)
    assert len(backend.applied) == 2
    assert backend.applied[-1].buttons == 0x2000

    # Keepalive replies with ack without overwriting sticks/buttons
    rx.process_data_datagram(make_dp(seq=12, flags=FLAG_KEEPALIVE, buttons=0), phone_addr, now=100.4)
    assert len(backend.applied) == 2
    assert len(sent) == 3

    # Disconnect resets controller immediately
    rx.process_data_datagram(make_dp(seq=13, flags=FLAG_DISCONNECT, buttons=0), phone_addr, now=100.5)
    assert backend.resets == 1


def test_receiver_resets_on_timeout_and_forwards_rumble():
    backend = FakeXInputBackend()
    sent = []
    rx = DroidPadReceiver(
        backend=backend,
        pc_name="TEST-PC",
        data_port=0,
        discovery_port=0,
        timeout_sec=1.5,
        send_udp=lambda payload, addr: sent.append((payload, addr)),
    )

    phone_addr = ("192.168.1.55", 52000)
    rx.process_data_datagram(make_dp(seq=1, buttons=0x4000), phone_addr, now=10.0)

    # Trigger rumble callback from virtual controller
    backend.rumble_cb(220, 90)
    magic, large, small, _ = struct.unpack("<2sBBH", sent[-1][0])
    assert magic == b"DR"
    assert large == 220
    assert small == 90

    # Timeout check before threshold does not reset
    rx.check_timeout(now=11.0)
    assert backend.resets == 0

    # Past threshold resets virtual controller to neutral
    rx.check_timeout(now=12.0)
    assert backend.resets == 1


def test_receiver_ignores_invalid_datagrams_and_handles_seq_wraparound():
    backend = FakeXInputBackend()
    sent = []
    rx = DroidPadReceiver(
        backend=backend,
        pc_name="TEST-PC",
        data_port=0,
        discovery_port=0,
        timeout_sec=2.0,
        send_udp=lambda payload, addr: sent.append((payload, addr)),
    )

    phone_addr = ("192.168.1.60", 53000)
    rx.process_data_datagram(b"BAD", phone_addr, now=1.0)
    assert len(backend.applied) == 0
    assert len(sent) == 0

    rx.process_data_datagram(make_dp(seq=0xFFFFFFFE, buttons=0x1000), phone_addr, now=2.0)
    rx.process_data_datagram(make_dp(seq=1, buttons=0x2000), phone_addr, now=2.1)
    assert [pkt.seq for pkt in backend.applied] == [0xFFFFFFFE, 1]


def test_vigem_backend_missing_dependency_guidance(monkeypatch):
    monkeypatch.setitem(sys.modules, "vgamepad", None)
    with pytest.raises(RuntimeError) as exc_info:
        ViGEmXInputBackend()
    msg = str(exc_info.value)
    assert "vgamepad" in msg
    assert "ViGEmBus" in msg


def test_serve_forever_cleans_up_sockets_and_backend_on_bind_failure(monkeypatch):
    created_sockets = []
    real_socket = socket.socket

    class FailingBindSocket:
        def __init__(self, *args, **kwargs):
            self._inner = real_socket(*args, **kwargs)
            self.closed = False
            created_sockets.append(self)

        def setsockopt(self, *args, **kwargs):
            return self._inner.setsockopt(*args, **kwargs)

        def settimeout(self, *args, **kwargs):
            return self._inner.settimeout(*args, **kwargs)

        def bind(self, addr):
            if len(created_sockets) == 2:
                raise OSError("Address already in use")
            return self._inner.bind(addr)

        def close(self):
            self.closed = True
            return self._inner.close()

    monkeypatch.setattr(receiver_mod.socket, "socket", FailingBindSocket)

    backend = FakeXInputBackend()
    rx = DroidPadReceiver(
        backend=backend,
        pc_name="TEST-PC",
        data_port=0,
        discovery_port=41891,
    )

    with pytest.raises(OSError, match="Address already in use"):
        rx.serve_forever()

    assert len(created_sockets) == 2
    assert all(sock.closed for sock in created_sockets)
    assert rx._data_sock is None
    assert rx._disc_sock is None
    assert backend.closed is True
