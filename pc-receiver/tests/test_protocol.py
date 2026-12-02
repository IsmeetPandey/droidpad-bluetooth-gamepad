import struct
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from protocol import (
    DEFAULT_DATA_PORT,
    DISCOVER_PROBE,
    DISCOVERY_PORT,
    FLAG_DISCONNECT,
    FLAG_INPUT,
    FLAG_KEEPALIVE,
    PACKET_VERSION,
    build_beacon_payload,
    encode_rumble_packet,
    parse_input_packet,
)


def test_parse_input_packet_valid_little_endian():
    raw = struct.pack(
        "<2sBBIHhhhhBB",
        b"DP",
        PACKET_VERSION,
        FLAG_INPUT,
        42,
        0x1001,  # A + DPAD_UP
        16000,
        -32767,
        -8000,
        12000,
        128,
        255,
    )
    pkt = parse_input_packet(raw)
    assert pkt is not None
    assert pkt.version == 2
    assert pkt.flags == FLAG_INPUT
    assert pkt.seq == 42
    assert pkt.buttons == 0x1001
    assert pkt.lx == 16000
    assert pkt.ly == -32767
    assert pkt.rx == -8000
    assert pkt.ry == 12000
    assert pkt.lt == 128
    assert pkt.rt == 255


def test_parse_input_packet_rejects_bad_magic_version_flags_and_length():
    assert parse_input_packet(b"DP\x02\x00") is None
    bad_magic = struct.pack("<2sBBIHhhhhBB", b"XX", 2, 0, 1, 0, 0, 0, 0, 0, 0, 0)
    assert parse_input_packet(bad_magic) is None
    bad_ver = struct.pack("<2sBBIHhhhhBB", b"DP", 1, 0, 1, 0, 0, 0, 0, 0, 0, 0)
    assert parse_input_packet(bad_ver) is None
    bad_flag = struct.pack("<2sBBIHhhhhBB", b"DP", 2, 9, 1, 0, 0, 0, 0, 0, 0, 0)
    assert parse_input_packet(bad_flag) is None


def test_encode_rumble_and_beacon_payload():
    rumble = encode_rumble_packet(large_motor=300, small_motor=-5, seq=0x1234)
    assert len(rumble) == 6
    magic, large, small, seq = struct.unpack("<2sBBH", rumble)
    assert magic == b"DR"
    assert large == 255
    assert small == 0
    assert seq == 0x1234

    assert DISCOVERY_PORT == 41891
    assert DEFAULT_DATA_PORT == 41892
    assert DISCOVER_PROBE == b"DROIDPAD_DISCOVER_V2"
    assert build_beacon_payload("MY-RIG", 41892) == b"DROIDPAD_XINPUT_V2|MY-RIG|41892"
    assert build_beacon_payload("MY|RIG", 41892) == b"DROIDPAD_XINPUT_V2|MY-RIG|41892"
    assert build_beacon_payload("   ", 41892) == b"DROIDPAD_XINPUT_V2|DroidPad-PC|41892"
