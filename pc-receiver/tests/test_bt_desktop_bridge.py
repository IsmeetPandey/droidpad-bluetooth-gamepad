import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bt_xinput_bridge as btb
import desktop_nav as dnav
import protocol
import receiver as rec


def test_desktop_navigator_select_start_chord_toggles_youtube_mode_and_maps_keys():
    events: list[tuple[int, bool]] = []
    nav = dnav.DesktopNavigator(send_key=lambda vk, is_down: events.append((vk, is_down)))

    assert nav.enabled is False

    # Gaming presses do not emit keyboard events while disabled
    gaming_pkt = protocol.InputPacket(
        version=2, flags=0, seq=1,
        buttons=dnav.XUSB_A | dnav.XUSB_DPAD_DOWN,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    assert nav.process_packet(gaming_pkt) is False
    assert events == []

    # Press Select+Start (Back+Start) chord to toggle YouTube/Desktop mode ON
    chord_down = protocol.InputPacket(
        version=2, flags=0, seq=2,
        buttons=dnav.XUSB_BACK | dnav.XUSB_START,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    nav.process_packet(chord_down)
    chord_up = protocol.InputPacket(
        version=2, flags=0, seq=3,
        buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    nav.process_packet(chord_up)
    assert nav.enabled is True

    # While Desktop/YouTube nav is enabled, A -> Space (Play/Pause) and Right -> VK_RIGHT (seek)
    yt_down = protocol.InputPacket(
        version=2, flags=0, seq=4,
        buttons=dnav.XUSB_A | dnav.XUSB_DPAD_RIGHT,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    assert nav.process_packet(yt_down) is True
    assert (dnav.VK_SPACE, True) in events
    assert (dnav.VK_RIGHT, True) in events

    events.clear()
    yt_up = protocol.InputPacket(
        version=2, flags=0, seq=5,
        buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    assert nav.process_packet(yt_up) is True
    assert (dnav.VK_SPACE, False) in events
    assert (dnav.VK_RIGHT, False) in events


def test_winmm_device_filter_never_selects_microsoft_vigem_xbox_controller():
    vigem_xbox = btb.WinmmDeviceCaps(
        joy_id=0, mid=0x045E, pid=0x028E, name="Controller (Xbox 360 For Windows)",
        num_buttons=10, num_axes=5, has_pov=True
    )
    droidpad_bt = btb.WinmmDeviceCaps(
        joy_id=1, mid=0x0000, pid=0x0000, name="Xbox Wireless Controller",
        num_buttons=16, num_axes=6, has_pov=True
    )

    assert btb.is_eligible_droidpad_bt_device(vigem_xbox) is False
    assert btb.is_eligible_droidpad_bt_device(droidpad_bt) is True


def test_winmm_mapper_maps_droidpad_bt_axes_hat_and_buttons_to_input_packet():
    # DirectInput buttons: bit 0 (South/A), bit 5 (R1/RB), bit 9 (Start)
    bt_buttons = (1 << 0) | (1 << 5) | (1 << 9)
    pkt = btb.map_winmm_state_to_input_packet(
        seq=42,
        x_pos=0,        # full left (-127 -> -32767)
        y_pos=0,        # top in HID (+32767 in XInput Y)
        z_pos=65535,    # full right (+32767)
        r_pos=65535,    # down in HID (-32767 in XInput Y)
        u_pos=65535,    # Rx LT full (255)
        v_pos=32768,    # Ry RT half (~128)
        pov=0,          # North (0 hundredths of deg -> DPAD_UP)
        buttons=bt_buttons,
    )

    assert pkt.seq == 42
    assert pkt.lx < -32000
    assert pkt.ly > 32000
    assert pkt.rx > 32000
    assert pkt.ry < -32000
    assert pkt.lt == 255
    assert 125 <= pkt.rt <= 130
    assert (pkt.buttons & protocol.FLAG_INPUT) == 0
    assert (pkt.buttons & dnav.XUSB_A) != 0
    assert (pkt.buttons & dnav.XUSB_RB) != 0
    assert (pkt.buttons & dnav.XUSB_START) != 0
    assert (pkt.buttons & dnav.XUSB_DPAD_UP) != 0


class _FakeXInputBackend:
    def __init__(self) -> None:
        self.applied: list[protocol.InputPacket] = []
        self.reset_count: int = 0

    def set_rumble_callback(self, callback) -> None:
        self._cb = callback

    def apply_input(self, packet: protocol.InputPacket) -> None:
        self.applied.append(packet)

    def reset(self) -> None:
        self.reset_count += 1

    def close(self) -> None:
        pass


def test_receiver_external_bt_packets_respect_select_start_desktop_nav_toggle():
    backend = _FakeXInputBackend()
    events: list[tuple[int, bool]] = []
    nav = dnav.DesktopNavigator(send_key=lambda vk, is_down: events.append((vk, is_down)))
    srv = rec.DroidPadReceiver(backend=backend, desktop_nav=nav, enable_bt_bridge=False)

    # Normal BT frame in Game Mode -> goes to ViGEm XInput backend
    game_pkt = protocol.InputPacket(
        version=2, flags=0, seq=1, buttons=dnav.XUSB_A,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    srv.apply_external_packet(game_pkt)
    assert len(backend.applied) == 1
    assert backend.reset_count == 0
    assert events == []

    # Select+Start chord press & release switches to YouTube/Desktop Nav -> resets ViGEm neutral
    srv.apply_external_packet(
        protocol.InputPacket(
            version=2, flags=0, seq=2, buttons=dnav.XUSB_BACK | dnav.XUSB_START,
            lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
        )
    )
    srv.apply_external_packet(
        protocol.InputPacket(
            version=2, flags=0, seq=3, buttons=0,
            lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
        )
    )
    assert nav.enabled is True
    assert backend.reset_count >= 1

    # Next A button in YouTube mode triggers VK_SPACE instead of adding a new game press
    prev_applied = len(backend.applied)
    srv.apply_external_packet(
        protocol.InputPacket(
            version=2, flags=0, seq=4, buttons=dnav.XUSB_A,
            lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
        )
    )
    assert len(backend.applied) == prev_applied
    assert (dnav.VK_SPACE, True) in events

    # Disconnecting Bluetooth releases active keys and resets backend neutral
    resets_before = backend.reset_count
    srv.on_external_disconnect()
    assert (dnav.VK_SPACE, False) in events
    assert backend.reset_count == resets_before + 1


def test_winmm_mapper_normalizes_non_65535_driver_axis_bounds():
    # Some Windows 10/11 Bluetooth HID drivers expose raw 8-bit logical bounds (0..255)
    # in JOYCAPSW instead of 0..65535; mapping must scale dynamically using caps bounds.
    pkt = btb.map_winmm_state_to_input_packet(
        seq=9,
        x_pos=255,   # max right in 0..255 driver range -> +32767
        y_pos=127,   # center
        z_pos=0,     # full left -> -32767
        r_pos=127,   # center
        u_pos=255,   # full trigger -> 255
        v_pos=0,     # released trigger -> 0
        pov=btb._JOY_POVCENTERED,
        buttons=0,
        x_range=(0, 255),
        y_range=(0, 255),
        z_range=(0, 255),
        r_range=(0, 255),
        u_range=(0, 255),
        v_range=(0, 255),
    )
    assert pkt.lx > 32000
    assert abs(pkt.ly) < 1500
    assert pkt.rx < -32000
    assert pkt.lt == 255
    assert pkt.rt == 0


def test_desktop_navigator_drives_browser_racing_games_with_triggers_and_wasd():
    events: list[tuple[int, bool]] = []
    nav = dnav.DesktopNavigator(
        initially_enabled=True,
        send_key=lambda vk, is_down: events.append((vk, is_down)),
    )

    drive_pkt = protocol.InputPacket(
        version=2, flags=0, seq=10, buttons=0,
        lx=-24000, ly=0, rx=0, ry=0, lt=0, rt=210,
    )
    assert nav.process_packet(drive_pkt) is True
    assert (dnav.VK_W, True) in events
    assert (dnav.VK_UP, True) in events
    assert (dnav.VK_A, True) in events
    assert (dnav.VK_LEFT, True) in events

    events.clear()
    brake_pkt = protocol.InputPacket(
        version=2, flags=0, seq=11, buttons=0,
        lx=24000, ly=0, rx=0, ry=0, lt=210, rt=0,
    )
    assert nav.process_packet(brake_pkt) is True
    assert (dnav.VK_W, False) in events
    assert (dnav.VK_S, True) in events
    assert (dnav.VK_DOWN, True) in events
    assert (dnav.VK_D, True) in events
    assert (dnav.VK_RIGHT, True) in events


def test_winmm_mapper_ignores_unmapped_trigger_axes_and_uses_l2_r2_button_bits():
    # When Windows winmm only exposes 4 axes (X, Y, Z, Rz) for Simulation Brake/Accelerator,
    # unmapped dwUpos/dwVpos often sit at 32767 (0x7FFF) with (0, 0) caps bounds:
    # rest MUST stay lt=0, rt=0, and L2/R2 button bits (6, 7) must still trigger full 255.
    idle_pkt = btb.map_winmm_state_to_input_packet(
        seq=1,
        x_pos=32767, y_pos=32767, z_pos=32767, r_pos=32767,
        u_pos=32767, v_pos=32767,
        pov=btb._JOY_POVCENTERED,
        buttons=0,
        num_axes=4,
        u_range=(0, 0),
        v_range=(0, 0),
    )
    assert idle_pkt.lt == 0
    assert idle_pkt.rt == 0
    assert idle_pkt.lx == 0 and idle_pkt.ly == 0 and idle_pkt.rx == 0 and idle_pkt.ry == 0

    trig_pkt = btb.map_winmm_state_to_input_packet(
        seq=2,
        x_pos=32767, y_pos=32767, z_pos=32767, r_pos=32767,
        u_pos=32767, v_pos=32767,
        pov=btb._JOY_POVCENTERED,
        buttons=(1 << 6) | (1 << 7),
        num_axes=4,
        u_range=(0, 0),
        v_range=(0, 0),
    )
    assert trig_pkt.lt == 255
    assert trig_pkt.rt == 255


def test_desktop_navigator_reset_clears_latched_chord_and_prevents_unexpected_toggle():
    events: list[tuple[int, bool]] = []
    nav = dnav.DesktopNavigator(send_key=lambda vk, is_down: events.append((vk, is_down)))

    chord_down = dnav.protocol.InputPacket(
        version=2, flags=0, seq=1,
        buttons=dnav.XUSB_BACK | dnav.XUSB_START,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ) if hasattr(dnav, "protocol") else protocol.InputPacket(
        version=2, flags=0, seq=1,
        buttons=dnav.XUSB_BACK | dnav.XUSB_START,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    nav.process_packet(chord_down)
    nav.reset()

    release = protocol.InputPacket(
        version=2, flags=0, seq=2,
        buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    )
    assert nav.process_packet(release) is False
    assert nav.enabled is False
    assert events == []


def test_desktop_navigator_chord_releases_held_keys_and_blocks_asymmetric_release_leak():
    events: list[tuple[int, bool]] = []
    nav = dnav.DesktopNavigator(send_key=lambda vk, is_down: events.append((vk, is_down)))

    # Toggle Desktop Nav ON
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=1,
        buttons=dnav.XUSB_BACK | dnav.XUSB_START,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=2,
        buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    assert nav.enabled is True

    # Hold A -> VK_SPACE down
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=3,
        buttons=dnav.XUSB_A, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    assert (dnav.VK_SPACE, True) in events
    events.clear()

    # Now press Select+Start while A was held -> must release held VK_SPACE
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=4,
        buttons=dnav.XUSB_A | dnav.XUSB_BACK | dnav.XUSB_START,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    assert (dnav.VK_SPACE, False) in events
    events.clear()

    # Toggle ON/OFF asymmetrically: Back releases 1 frame before Start
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=5,
        buttons=dnav.XUSB_START, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=6,
        buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    assert nav.enabled is False
    # Re-enable with asymmetric release (Start kept 1 frame) -> must NOT leak VK_RETURN
    events.clear()
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=7,
        buttons=dnav.XUSB_BACK | dnav.XUSB_START,
        lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=8,
        buttons=dnav.XUSB_START, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    nav.process_packet(protocol.InputPacket(
        version=2, flags=0, seq=9,
        buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0,
    ))
    assert nav.enabled is True
    assert all(vk != dnav.VK_RETURN for vk, _ in events)


def test_winmm_device_filter_rejects_all_microsoft_vid_045e_controllers():
    real_xbox_bt = btb.WinmmDeviceCaps(
        joy_id=2, mid=0x045E, pid=0x0B13, name="Bluetooth XINPUT compatible input device",
        num_buttons=16, num_axes=6, has_pov=True,
    )
    assert btb.is_eligible_droidpad_bt_device(real_xbox_bt) is False


def test_winmm_mapper_5_axis_signed_rx_mirror_keeps_triggers_zero_at_rest():
    # When DroidPad HID declares 5 signed axes (X, Y, Z, Rz, Rx where Rx mirrors Rz for Chromium axes[3]),
    # num_axes is 5 and u_pos (Rx) rests at center (32767) with valid u_range (0, 65535).
    # Mapper must NOT misread centered u_pos as 50% LT trigger.
    idle_pkt = btb.map_winmm_state_to_input_packet(
        seq=1,
        x_pos=32767, y_pos=32767, z_pos=32767, r_pos=32767,
        u_pos=32767, v_pos=32767,
        pov=btb._JOY_POVCENTERED,
        buttons=0,
        num_axes=5,
        u_range=(0, 65535),
        v_range=(0, 0),
    )
    assert idle_pkt.lt == 0
    assert idle_pkt.rt == 0

    down_right_stick = btb.map_winmm_state_to_input_packet(
        seq=2,
        x_pos=32767, y_pos=32767, z_pos=32767, r_pos=65535,
        u_pos=65535, v_pos=32767,
        pov=btb._JOY_POVCENTERED,
        buttons=(1 << 6) | (1 << 7),
        num_axes=5,
        u_range=(0, 65535),
        v_range=(0, 0),
    )
    assert down_right_stick.ry == -32767
    assert down_right_stick.lt == 255
    assert down_right_stick.rt == 255




