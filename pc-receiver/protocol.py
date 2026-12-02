from __future__ import annotations

from dataclasses import dataclass
import struct
from typing import Optional

DISCOVERY_PORT = 41891
DEFAULT_DATA_PORT = 41892
PACKET_VERSION = 2

FLAG_INPUT = 0
FLAG_KEEPALIVE = 1
FLAG_DISCONNECT = 2

DISCOVER_PROBE = b"DROIDPAD_DISCOVER_V2"
BEACON_PREFIX = "DROIDPAD_XINPUT_V2"

INPUT_STRUCT = struct.Struct("<2sBBIHhhhhBB")
RUMBLE_STRUCT = struct.Struct("<2sBBH")


@dataclass(frozen=True)
class InputPacket:
    version: int
    flags: int
    seq: int
    buttons: int
    lx: int
    ly: int
    rx: int
    ry: int
    lt: int
    rt: int


def parse_input_packet(data: bytes) -> Optional[InputPacket]:
    """Parse a 20-byte DP little-endian input datagram, returning None if invalid."""
    if len(data) < INPUT_STRUCT.size:
        return None
    magic, version, flags, seq, buttons, lx, ly, rx, ry, lt, rt = INPUT_STRUCT.unpack_from(data, 0)
    if magic != b"DP" or version != PACKET_VERSION:
        return None
    if flags not in (FLAG_INPUT, FLAG_KEEPALIVE, FLAG_DISCONNECT):
        return None
    return InputPacket(
        version=version,
        flags=flags,
        seq=seq,
        buttons=buttons,
        lx=lx,
        ly=ly,
        rx=rx,
        ry=ry,
        lt=lt,
        rt=rt,
    )


def encode_rumble_packet(large_motor: int, small_motor: int, seq: int) -> bytes:
    """Encode a 6-byte DR little-endian rumble/ack datagram."""
    large = max(0, min(255, int(large_motor)))
    small = max(0, min(255, int(small_motor)))
    return RUMBLE_STRUCT.pack(b"DR", large, small, int(seq) & 0xFFFF)


def build_beacon_payload(pc_name: str, udp_port: int) -> bytes:
    """Build the LAN discovery response payload for UDP port 41891."""
    clean_name = pc_name.replace("|", "-").strip() or "DroidPad-PC"
    return f"{BEACON_PREFIX}|{clean_name}|{int(udp_port)}".encode("utf-8")
